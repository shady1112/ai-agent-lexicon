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
        List<DictionaryEntry> evidence = retrieve(message);
        if (!llm.isConfigured()) {
            return new AgentReply(intent, summarize(intent, evidence), evidence, "offline-stub");
        }
        LlmPort.ChatResult result = llm.chat(List.of(
                new LlmPort.Message("system", systemPrompt()),
                new LlmPort.Message("user", userPrompt(intent, message, evidence))));
        return new AgentReply(intent, result.content(), evidence, result.model());
    }

    private List<DictionaryEntry> retrieve(String message) {
        List<DictionaryEntry> found = new ArrayList<>();
        for (String token : tokenizer.tokenize(message)) {
            String lemma = repository.resolveLemma(token)
                    .orElseGet(() -> tokenizer.lemmatize(token));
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
        return found;
    }

    private String systemPrompt() {
        return """
                You are Lexicon Agent, an English dictionary assistant.
                Answer ONLY from the dictionary evidence provided. If the evidence
                does not cover the question, say so explicitly instead of guessing.
                Cite entries as [headword]. Reply in the user's language.
                """;
    }

    private String userPrompt(Intent intent, String message, List<DictionaryEntry> evidence) {
        StringBuilder sb = new StringBuilder();
        sb.append("Intent: ").append(intent).append("\nQuestion: ").append(message)
          .append("\n\nDictionary evidence:\n");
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
            return "词典中未检索到相关词条（离线模式，未调用 LLM）。请先导入词典数据，或配置 LLM 后重试。";
        }
        StringBuilder sb = new StringBuilder();
        for (DictionaryEntry e : evidence) {
            sb.append(e.headword());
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
