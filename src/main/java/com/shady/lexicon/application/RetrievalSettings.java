package com.shady.lexicon.application;

/**
 * Hybrid-retrieval knobs (stage 2). Bound from lexicon.retrieval.* /
 * LEXICON_VECTOR_* environment variables in EmbeddingConfig.
 *
 * vectorEnabled=false (the default) reproduces stage-1 behaviour exactly:
 * exact -> lemma -> keyword, no embedding call, no vector query.
 *
 * minVectorScore is the cosine-similarity floor for vector hits. It is
 * the guardrail that keeps "nearest neighbour exists for everything" from
 * breaking the no-evidence/no-LLM rule: below the floor, a vector hit is
 * not evidence. Calibrate per embedding model on an eval set before
 * enabling in production; defaults are 0.45 for provider embeddings and
 * 0.50 for the hash demo (whose scores are token-overlap, not semantics).
 */
public record RetrievalSettings(
        boolean vectorEnabled,
        int topK,
        double keywordWeight,
        double vectorWeight,
        int rrfK,
        double minVectorScore) {

    public RetrievalSettings {
        topK = Math.max(1, Math.min(topK, 20));
        keywordWeight = keywordWeight < 0 ? 0 : keywordWeight;
        vectorWeight = vectorWeight < 0 ? 0 : vectorWeight;
        rrfK = rrfK <= 0 ? 60 : rrfK;
        minVectorScore = Math.max(-1.0, Math.min(minVectorScore, 1.0));
    }

    /** Stage-1 behaviour: vector retrieval off. */
    public static RetrievalSettings lexicalOnly() {
        return new RetrievalSettings(false, 5, 1.0, 1.0, 60, 0.45);
    }

    /** Candidates fetched per channel before fusion. */
    public int candidateK() {
        return Math.max(topK * 3, 15);
    }
}
