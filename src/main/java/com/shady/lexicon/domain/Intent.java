package com.shady.lexicon.domain;

/** User intents the agent router recognises. Extend via the intent classifier. */
public enum Intent {
    LOOKUP,        // 查词: definition of a word
    EXPLAIN,       // 解释: explain a word/sentence in context
    EXAMPLE,       // 造句: example sentences
    WORD_FORM,     // 词形: inflections, derivatives
    ETYMOLOGY,     // 词源
    COLLOCATION,   // 搭配
    SYNONYM_ANTONYM,
    TRANSLATE,
    CHAT           // fallback
}
