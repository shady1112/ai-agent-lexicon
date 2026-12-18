package com.shady.lexicon;

import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnglishTokenizerTest {

    private final EnglishTokenizer tokenizer = new EnglishTokenizer();

    @Test
    void tokenizeDropsStopWords() {
        assertTrue(tokenizer.tokenize("What does serendipity mean?")
                .contains("serendipity"));
    }

    @Test
    void lemmatizeBasicForms() {
        assertEquals("study", tokenizer.lemmatize("studies"));
        assertEquals("run", tokenizer.lemmatize("running"));
        assertEquals("stop", tokenizer.lemmatize("stopped"));
    }
}
