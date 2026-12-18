package com.shady.lexicon.infrastructure.text;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lightweight English tokenizer + naive lemmatizer for the skeleton.
 * Production path (see docs/AI-AGENT-DESIGN.md): OpenNLP / Stanford CoreNLP /
 * spaCy sidecar for POS tagging and true lemmatization; HanLP / jieba for Chinese.
 */
@Component
public class EnglishTokenizer {

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "was", "were", "to", "of", "in", "on",
            "what", "does", "do", "mean", "means", "please", "explain");

    public List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null) {
            return tokens;
        }
        for (String raw : text.toLowerCase(Locale.ROOT).split("[^a-z'-]+")) {
            String token = raw.replaceAll("^'+|'+$", "");
            if (!token.isBlank() && !STOP_WORDS.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    /** Very small rule-based lemmatizer; dictionary word_form table takes precedence. */
    public String lemmatize(String token) {
        String t = token.toLowerCase(Locale.ROOT);
        if (t.endsWith("ies") && t.length() > 4) return t.substring(0, t.length() - 3) + "y";
        if (t.endsWith("ing") && t.length() > 5) return undouble(t.substring(0, t.length() - 3));
        if (t.endsWith("ed") && t.length() > 4) return undouble(t.substring(0, t.length() - 2));
        if (t.endsWith("es") && t.length() > 3) return t.substring(0, t.length() - 2);
        if (t.endsWith("s") && t.length() > 3) return t.substring(0, t.length() - 1);
        return t;
    }

    /** running -> runn -> run; stopped -> stopp -> stop. */
    private String undouble(String stem) {
        int n = stem.length();
        if (n >= 2 && stem.charAt(n - 1) == stem.charAt(n - 2)
                && "bcdfgklmnprstz".indexOf(stem.charAt(n - 1)) >= 0) {
            return stem.substring(0, n - 1);
        }
        return stem;
    }
}
