package com.shady.lexicon.infrastructure.embedding;

import com.shady.lexicon.application.EmbeddingPort;

import java.util.List;
import java.util.Optional;

/**
 * Vector retrieval off (LEXICON_VECTOR_ENABLED=false, the default) or not
 * configured (no provider key in auto mode). The agent checks
 * isAvailable() and runs pure lexical retrieval -- degradation is a
 * configuration state, never an error.
 */
public class DisabledEmbeddingClient implements EmbeddingPort {

    private final int dimension;

    public DisabledEmbeddingClient(int dimension) {
        this.dimension = dimension <= 0 ? 1024 : dimension;
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public String modelName() {
        return "none";
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public boolean isSemantic() {
        return false;
    }

    @Override
    public Optional<float[]> embedQuery(String text) {
        return Optional.empty();
    }

    @Override
    public List<float[]> embedAll(List<String> texts) {
        return List.of();
    }
}
