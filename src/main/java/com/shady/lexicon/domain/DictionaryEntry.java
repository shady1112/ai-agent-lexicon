package com.shady.lexicon.domain;

import java.util.List;

/** A headword entry with its senses, as returned by retrieval. */
public record DictionaryEntry(
        String headword,
        String lemma,
        String phoneticUk,
        String phoneticUs,
        String sourceCode,
        List<Sense> senses) {

    public record Sense(
            String partOfSpeech,
            String definitionEn,
            String definitionZh,
            String exampleEn,
            List<String> synonyms,
            List<String> antonyms,
            List<String> collocations) {
    }
}
