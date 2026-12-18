package com.shady.lexicon.application;

import com.shady.lexicon.domain.DictionaryEntry;

import java.util.List;
import java.util.Optional;

/** Retrieval port over the dictionary store (exact, fuzzy, full-text, vector). */
public interface DictionaryRepository {

    Optional<DictionaryEntry> findByHeadword(String headword);

    /** Resolve an inflected form to its lemma (ran -> run). */
    Optional<String> resolveLemma(String form);

    /** Keyword (BM25/tsvector) search over definitions and examples. */
    List<DictionaryEntry> keywordSearch(String query, int limit);

    /** Vector search over sense embeddings; empty when embeddings are not built yet. */
    List<DictionaryEntry> vectorSearch(float[] queryEmbedding, int limit);
}
