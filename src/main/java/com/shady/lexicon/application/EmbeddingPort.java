package com.shady.lexicon.application;

import java.util.List;
import java.util.Optional;

/**
 * Port to an embedding provider (stage 2 hybrid retrieval).
 *
 * Implementations live in infrastructure.embedding:
 *   - OpenAiCompatibleEmbeddingAdapter: any OpenAI-compatible /embeddings
 *     endpoint. Default target is Zhipu embedding-3; a local model server
 *     (e.g. Ollama + bge-m3) works through the same adapter. DeepSeek's
 *     API offers chat models only, no embedding endpoint (verified
 *     2026-12-18), so generation and embedding providers are separate.
 *   - HashEmbeddingClient: offline deterministic bag-of-words hashing.
 *     DEMO ONLY -- token overlap, not semantics.
 *   - DisabledEmbeddingClient: vector retrieval off / not configured;
 *     the agent degrades to pure lexical retrieval without erroring.
 *
 * The model name is part of the contract: stored vectors are keyed by it
 * (sense_embedding.model), and a query vector is only comparable with
 * vectors from the same model.
 */
public interface EmbeddingPort {

    /** True when this client can actually embed (enabled + configured). */
    boolean isAvailable();

    /** Model identifier matching sense_embedding.model, e.g. embedding-3. */
    String modelName();

    /** Vector dimension; must match the sense_embedding column (V5: 1024). */
    int dimension();

    /** True for real semantic embeddings, false for the hash demo. */
    boolean isSemantic();

    /**
     * Embed one query text. Empty when unavailable; provider failures
     * throw, and the caller degrades to lexical retrieval.
     */
    Optional<float[]> embedQuery(String text);

    /** Embed a batch (used by tests and future online indexing). */
    List<float[]> embedAll(List<String> texts);
}
