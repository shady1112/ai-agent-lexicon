package com.shady.lexicon.application;

import com.shady.lexicon.domain.Intent;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Rule-first intent routing; ambiguous cases fall through to the LLM classifier
 * in production. Rules are cheap, deterministic and auditable.
 */
@Component
public class IntentRouter {

    public Intent route(String message) {
        String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (containsAny(m, "造句", "例句", "example sentence", "make a sentence")) return Intent.EXAMPLE;
        if (containsAny(m, "词源", "etymology", "origin of")) return Intent.ETYMOLOGY;
        if (containsAny(m, "搭配", "collocation")) return Intent.COLLOCATION;
        if (containsAny(m, "近义词", "反义词", "synonym", "antonym")) return Intent.SYNONYM_ANTONYM;
        if (containsAny(m, "词形", "复数", "过去式", "plural", "past tense")) return Intent.WORD_FORM;
        if (containsAny(m, "翻译", "translate")) return Intent.TRANSLATE;
        if (containsAny(m, "解释", "什么意思", "explain", "what does")) return Intent.EXPLAIN;
        if (m.trim().split("\\s+").length <= 3) return Intent.LOOKUP;
        return Intent.CHAT;
    }

    private boolean containsAny(String text, String... keys) {
        for (String k : keys) {
            if (text.contains(k)) return true;
        }
        return false;
    }
}
