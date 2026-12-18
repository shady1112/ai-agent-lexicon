package com.shady.lexicon.application;

import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.domain.Intent;
import com.shady.lexicon.infrastructure.embedding.DisabledEmbeddingClient;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Agent orchestration (plan -> retrieve -> ground -> generate):
 * 1. Route intent. 2. Extract candidate headwords (tokenize + lemmatize).
 * 3. Retrieve dictionary evidence: exact -> lemma first (a known headword
 *    needs no fuzzy help); otherwise hybrid recall -- lexical (FTS/trigram)
 *    plus, when enabled, pgvector semantic recall -- fused with RRF
 *    (stage 2). Vector hits below the cosine floor are not evidence, and
 *    any embedding/vector failure degrades to lexical-only.
 * 4. Generate an answer grounded ONLY in retrieved evidence, with citations.
 * When no LLM is configured, returns a structured evidence summary instead of
 * hallucinating — the service stays useful and testable offline.
 */
@Service
public class LexiconAgentService {

    private static final Logger log = LoggerFactory.getLogger(LexiconAgentService.class);

    /** Grounding-guardrail answer, shared by blocking and streaming chat. */
    static final String NOT_FOUND_TEXT =
            "词典中未收录与该问题相关的词条，无法给出有依据的释义。"
                    + "请确认拼写，或导入更完整的词典数据（ECDICT/Wiktextract）后重试。";

    /** Question boilerplate stripped before embedding the query text. */
    private static final List<String> QUERY_STOP_PHRASES = List.of(
            "是什么意思", "什么意思", "请解释一下", "请解释", "解释一下",
            "what does", "what is the meaning of", "meaning of", "please explain", "explain");

    private final IntentRouter router;
    private final EnglishTokenizer tokenizer;
    private final DictionaryRepository repository;
    private final LlmPort llm;
    private final EmbeddingPort embedding;
    private final RetrievalSettings retrievalSettings;

    /** Stage-1 wiring: lexical retrieval only. */
    public LexiconAgentService(IntentRouter router, EnglishTokenizer tokenizer,
                               DictionaryRepository repository, LlmPort llm) {
        this(router, tokenizer, repository, llm,
                new DisabledEmbeddingClient(1024), RetrievalSettings.lexicalOnly());
    }

    @Autowired
    public LexiconAgentService(IntentRouter router, EnglishTokenizer tokenizer,
                               DictionaryRepository repository, LlmPort llm,
                               EmbeddingPort embedding, RetrievalSettings retrievalSettings) {
        this.router = router;
        this.tokenizer = tokenizer;
        this.repository = repository;
        this.llm = llm;
        this.embedding = embedding;
        this.retrievalSettings = retrievalSettings;
    }

    public record AgentReply(Intent intent, String answer,
                             List<DictionaryEntry> evidence, String model) {
    }

    public AgentReply chat(String message) {
        Intent intent = router.route(message);
        Retrieval retrieval = retrieve(message);
        List<DictionaryEntry> evidence = retrieval.evidence();
        if (evidence.isEmpty()) {
            // Grounding guardrail: never let the model invent a definition
            // for a word the dictionary does not contain. Short-circuit
            // before any LLM call (also saves tokens/cost).
            return new AgentReply(intent, NOT_FOUND_TEXT,
                    evidence, "none (no evidence)");
        }
        if (!llm.isConfigured()) {
            return new AgentReply(intent, summarize(intent, evidence), evidence, "offline-stub");
        }
        LlmPort.ChatResult result = llm.chat(List.of(
                new LlmPort.Message("system", systemPrompt()),
                new LlmPort.Message("user", userPrompt(intent, message, retrieval))));
        return new AgentReply(intent, result.content(), evidence, result.model());
    }

    // ------------------------------------------------------------------
    // Stage 3: streaming chat (SSE). Event order is always:
    //   evidence -> delta* -> done        (success, incl. no-evidence)
    //   evidence -> delta* -> error       (provider failure mid-stream)
    //   error                             (retrieval failed pre-evidence)
    // Client disconnect surfaces as StreamCancelledException from the sink
    // (or isCancelled) and stops everything silently: no done, no error.
    // ------------------------------------------------------------------

    /** Downstream of a streaming answer; implemented by the API layer. */
    public interface StreamSink {
        void onEvidence(Intent intent, List<DictionaryEntry> evidence);

        void onDelta(String text);

        void onDone(StreamDone done);

        void onError(String code, String message, boolean retryable);

        default boolean isCancelled() {
            return false;
        }
    }

    /** Terminal metadata of a successful stream (the SSE done event). */
    public record StreamDone(Intent intent, String model, String mode,
                             int promptTokens, int completionTokens,
                             String finishReason) {
    }

    public void chatStream(String message, StreamSink sink) {
        Intent intent = router.route(message);
        Retrieval retrieval;
        try {
            retrieval = retrieve(message);
        } catch (RuntimeException e) {
            log.warn("Retrieval failed before streaming: {}", e.getMessage());
            if (!sink.isCancelled()) {
                sink.onError("RETRIEVAL_ERROR",
                        "Dictionary retrieval failed; please retry.", true);
            }
            return;
        }
        List<DictionaryEntry> evidence = retrieval.evidence();
        try {
            sink.onEvidence(intent, evidence);
            if (evidence.isEmpty()) {
                // Same guardrail as chat(): stream the not-in-dictionary
                // answer, never call the LLM without evidence.
                emitChunked(sink, NOT_FOUND_TEXT);
                sink.onDone(new StreamDone(intent, "none (no evidence)",
                        "no-evidence", 0, 0, "no_evidence"));
                return;
            }
            if (!llm.isConfigured()) {
                emitChunked(sink, summarize(intent, evidence));
                sink.onDone(new StreamDone(intent, "offline-stub", "offline",
                        0, 0, "stop"));
                return;
            }
            LlmPort.StreamResult result = llm.chatStream(List.of(
                    new LlmPort.Message("system", systemPrompt()),
                    new LlmPort.Message("user", userPrompt(intent, message, retrieval))),
                    new LlmPort.StreamHandler() {
                        @Override
                        public void onDelta(String text) {
                            sink.onDelta(text);
                        }

                        @Override
                        public boolean isCancelled() {
                            return sink.isCancelled();
                        }
                    });
            if (sink.isCancelled()) {
                return;
            }
            sink.onDone(new StreamDone(intent, result.model(), llm.mode(),
                    result.promptTokens(), result.completionTokens(),
                    result.finishReason() == null ? "stop" : result.finishReason()));
        } catch (LlmPort.StreamCancelledException e) {
            // Client disconnected: upstream already aborted by the adapter;
            // nothing more may be sent on this stream.
            log.debug("Stream cancelled by client (intent={})", intent);
        } catch (LlmPort.StreamException e) {
            if (!sink.isCancelled()) {
                sink.onError(e.code(), e.getMessage(), e.retryable());
            }
        } catch (RuntimeException e) {
            log.warn("Streaming chat failed (intent={}): {}", intent, e.getMessage());
            if (!sink.isCancelled()) {
                sink.onError("INTERNAL_ERROR",
                        "Streaming answer failed; please retry.", true);
            }
        }
    }

    private void emitChunked(StreamSink sink, String text) {
        for (String chunk : LlmPort.chunkText(text, 32)) {
            if (sink.isCancelled()) {
                throw new LlmPort.StreamCancelledException();
            }
            sink.onDelta(chunk);
        }
    }

    private record Retrieval(List<DictionaryEntry> evidence, List<String> formNotes) {
    }

    private Retrieval retrieve(String message) {
        List<DictionaryEntry> found = new ArrayList<>();
        List<String> formNotes = new ArrayList<>();
        for (String token : tokenizer.tokenize(message)) {
            String lemma = repository.resolveLemma(token)
                    .orElseGet(() -> tokenizer.lemmatize(token));
            if (!lemma.equals(token)) {
                // Tell the model the inflection was resolved, otherwise a
                // strictly-grounded model refuses to equate ran with run.
                formNotes.add(token + " is an inflected form of " + lemma);
            }
            Optional<DictionaryEntry> entry = repository.findByHeadword(lemma);
            if (entry.isEmpty() && !lemma.equals(token)) {
                entry = repository.findByHeadword(token);
            }
            entry.ifPresent(e -> {
                if (found.stream().noneMatch(x -> x.headword().equals(e.headword()))) {
                    found.add(e);
                }
            });
            if (found.size() >= 3) break;
        }
        if (found.isEmpty()) {
            found.addAll(hybridSearch(message, retrievalSettings.topK()));
        }
        return new Retrieval(found, formNotes);
    }

    /**
     * Hybrid recall for descriptive queries with no exact headword:
     * lexical channel always runs; vector channel runs only when enabled
     * and configured, and its hits must clear the cosine floor. Fusion is
     * weighted RRF. Any embedding/vector failure degrades to lexical-only
     * (logged, never propagated) -- retrieval must not take chat down.
     * Also backs POST /api/v1/words/search.
     */
    public List<DictionaryEntry> hybridSearch(String query, int limit) {
        int topK = Math.max(1, Math.min(limit, 20));
        if (!retrievalSettings.vectorEnabled() || !embedding.isAvailable()) {
            // Stage-1 behaviour, byte for byte: keyword search only.
            return repository.keywordSearch(query, topK);
        }
        int candidates = retrievalSettings.candidateK();
        List<DictionaryEntry> lexical = repository.keywordSearch(query, candidates);
        List<DictionaryEntry> vector = vectorChannel(query, candidates);
        if (vector.isEmpty()) {
            return lexical.stream().limit(topK).toList();
        }
        if (lexical.isEmpty()) {
            return vector.stream().limit(topK).toList();
        }
        return RankFusion.fuse(List.of(
                new RankFusion.WeightedList(lexical, retrievalSettings.keywordWeight()),
                new RankFusion.WeightedList(vector, retrievalSettings.vectorWeight())),
                retrievalSettings.rrfK(), topK);
    }

    private List<DictionaryEntry> vectorChannel(String query, int candidates) {
        try {
            Optional<float[]> queryVector = embedding.embedQuery(cleanQuery(query));
            if (queryVector.isEmpty()) {
                return List.of();
            }
            return repository.vectorSearch(queryVector.get(), embedding.modelName(), candidates)
                    .stream()
                    .filter(hit -> hit.score() >= retrievalSettings.minVectorScore())
                    .map(DictionaryRepository.ScoredEntry::entry)
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Vector retrieval failed (model={}); degrading to lexical-only: {}",
                    embedding.modelName(), e.getMessage());
            return List.of();
        }
    }

    /** Strip question boilerplate so it does not dominate the query vector. */
    static String cleanQuery(String query) {
        String cleaned = query == null ? "" : query;
        for (String phrase : QUERY_STOP_PHRASES) {
            cleaned = cleaned.replace(phrase, " ");
        }
        cleaned = cleaned.replaceAll("[?？。!！]+", " ").replaceAll("\\s+", " ").trim();
        return cleaned.isBlank() ? query : cleaned;
    }

    private String systemPrompt() {
        return """
                You are Lexicon Agent, an English dictionary assistant.
                Answer ONLY from the dictionary evidence provided. If the evidence
                does not cover the question, say so explicitly instead of guessing.
                Cite entries as [headword]. Reply in the user's language.
                A 'Form resolution' line is dictionary evidence: the inflected
                form shares the lemma entry's definition, so answer for the
                form the user asked about using the lemma's senses.
                """;
    }

    private String userPrompt(Intent intent, String message, Retrieval retrieval) {
        List<DictionaryEntry> evidence = retrieval.evidence();
        StringBuilder sb = new StringBuilder();
        sb.append("Intent: ").append(intent).append("\nQuestion: ").append(message)
          .append("\n\nDictionary evidence:\n");
        for (String note : retrieval.formNotes()) {
            sb.append("Form resolution: ").append(note).append("\n");
        }
        for (DictionaryEntry e : evidence) {
            sb.append("[").append(e.headword()).append("] source=").append(e.sourceCode()).append("\n");
            for (DictionaryEntry.Sense s : e.senses()) {
                sb.append("- (").append(s.partOfSpeech()).append(") ").append(s.definitionEn());
                if (s.definitionZh() != null) sb.append(" / ").append(s.definitionZh());
                if (s.exampleEn() != null) sb.append(" e.g. ").append(s.exampleEn());
                sb.append("\n");
            }
        }
        if (evidence.isEmpty()) sb.append("(no evidence retrieved)\n");
        return sb.toString();
    }

    private String summarize(Intent intent, List<DictionaryEntry> evidence) {
        if (evidence.isEmpty()) {
            return "词典中未收录相关词条（离线模式，未调用 LLM）。请先导入词典数据，或配置 LLM 后重试。";
        }
        StringBuilder sb = new StringBuilder();
        for (DictionaryEntry e : evidence) {
            sb.append(e.headword()).append(" [source: ").append(e.sourceCode()).append("]");
            if (e.phoneticUk() != null) sb.append(" /").append(e.phoneticUk()).append("/");
            sb.append("\n");
            for (DictionaryEntry.Sense s : e.senses()) {
                sb.append("  [").append(s.partOfSpeech()).append("] ").append(s.definitionEn());
                if (s.definitionZh() != null) sb.append("（").append(s.definitionZh()).append("）");
                sb.append("\n");
                if (s.exampleEn() != null) sb.append("  e.g. ").append(s.exampleEn()).append("\n");
            }
        }
        return sb.toString().trim();
    }
}
