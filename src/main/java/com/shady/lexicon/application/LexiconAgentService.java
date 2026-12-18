package com.shady.lexicon.application;

import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.domain.Intent;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Agent orchestration (plan -> retrieve -> ground -> generate):
 * 1. Route intent. 2. Extract candidate headwords (tokenize + lemmatize).
 * 3. Retrieve dictionary evidence (exact -> lemma -> keyword; vector in prod).
 * 4. Generate an answer grounded ONLY in retrieved evidence, with citations.
 * When no LLM is configured, returns a structured evidence summary instead of
 * hallucinating — the service stays useful and testable offline.
 */
@Service
public class LexiconAgentService {

    private final IntentRouter router;
    private final EnglishTokenizer tokenizer;
    private final DictionaryRepository repository;
    private final LlmPort llm;

    public LexiconAgentService(IntentRouter router, EnglishTokenizer tokenizer,
                               DictionaryRepository repository, LlmPort llm) {
        this.router = router;
        this.tokenizer = tokenizer;
        this.repository = repository;
        this.llm = llm;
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
            return new AgentReply(intent,
                    "词典中未收录与该问题相关的词条，无法给出有依据的释义。"
                            + "请确认拼写，或导入更完整的词典数据（ECDICT/Wiktextract）后重试。",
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
            found.addAll(repository.keywordSearch(message, 5));
        }
        return new Retrieval(found, formNotes);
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
