package com.shady.lexicon.application;

import com.shady.lexicon.domain.DictionaryEntry;

import java.util.List;
import java.util.Optional;

/** Retrieval port over the dictionary store (exact, fuzzy, full-text, vector). */
public interface DictionaryRepository {

    /** An entry with its channel score (cosine similarity for vector hits). */
    record ScoredEntry(DictionaryEntry entry, double score) {
    }

    /**
     * Exact headword lookup (case-insensitive). Deliberately does NOT match
     * on the lemma column: findByHeadword("run") must not return the thin
     * "ran"/"running" entries whose lemma is run. Inflected forms resolve
     * through resolveLemma first (lemma-priority), then this lookup.
     */
    Optional<DictionaryEntry> findByHeadword(String headword);

    /** Resolve an inflected form to its lemma (ran -> run). */
    Optional<String> resolveLemma(String form);

    /** Keyword search over definitions/examples, best first (FTS + trigram). */
    List<DictionaryEntry> keywordSearch(String query, int limit);

    /**
     * Vector search over sense embeddings for one model, best first with
     * cosine-similarity scores. Empty when no vectors exist for the model
     * or the query dimension does not match the stored dimension.
     */
    List<ScoredEntry> vectorSearch(float[] queryEmbedding, String model, int limit);
}
