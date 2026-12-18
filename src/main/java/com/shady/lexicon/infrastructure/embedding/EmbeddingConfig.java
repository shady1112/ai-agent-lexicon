package com.shady.lexicon.infrastructure.embedding;

import com.shady.lexicon.application.EmbeddingPort;
import com.shady.lexicon.application.RetrievalSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Selects the embedding implementation and hybrid-retrieval settings
 * (stage 2). Degradation is a configuration state, never a startup error:
 *
 *   LEXICON_VECTOR_ENABLED=false (default) -> DisabledEmbeddingClient,
 *       pure lexical retrieval, exactly stage-1 behaviour.
 *   EMBEDDING_MODE=hash     -> offline hash demo vectors (non-semantic).
 *   EMBEDDING_MODE=openai   -> provider adapter; without EMBEDDING_API_KEY
 *       (and without EMBEDDING_ALLOW_NO_KEY=true for a local model server)
 *       it degrades to Disabled with a warning instead of failing.
 *   EMBEDDING_MODE=auto     -> provider adapter when a key is set (or
 *       keyless local operation is allowed), otherwise Disabled. Auto
 *       never silently substitutes hash vectors for a real model.
 *   EMBEDDING_MODE=disabled -> Disabled regardless of the enabled flag.
 */
@Configuration
public class EmbeddingConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingConfig.class);

    @Bean
    public EmbeddingPort embeddingPort(
            @Value("${lexicon.vector.enabled:false}") boolean enabled,
            @Value("${lexicon.embedding.mode:auto}") String mode,
            @Value("${lexicon.embedding.base-url:https://open.bigmodel.cn/api/paas/v4}") String baseUrl,
            @Value("${lexicon.embedding.api-key:}") String apiKey,
            @Value("${lexicon.embedding.model:embedding-3}") String model,
            @Value("${lexicon.embedding.dimension:1024}") int dimension,
            @Value("${lexicon.embedding.send-dimensions:true}") boolean sendDimensions,
            @Value("${lexicon.embedding.allow-no-key:false}") boolean allowNoKey,
            @Value("${lexicon.embedding.timeout-seconds:30}") int timeoutSeconds,
            @Value("${lexicon.embedding.max-retries:2}") int maxRetries) {
        EmbeddingPort port = select(enabled, mode, baseUrl, apiKey, model, dimension,
                sendDimensions, allowNoKey, timeoutSeconds, maxRetries);
        if (enabled && !port.isAvailable()) {
            log.warn("Vector retrieval enabled but no embedding provider is configured "
                    + "(mode={}, key set={}); degrading to lexical retrieval. "
                    + "Set EMBEDDING_API_KEY, EMBEDDING_MODE=hash for the offline demo, "
                    + "or EMBEDDING_ALLOW_NO_KEY=true for a local model server.",
                    mode, apiKey != null && !apiKey.isBlank());
        } else if (port.isAvailable()) {
            log.info("Vector retrieval on: model={} dimension={} semantic={}",
                    port.modelName(), port.dimension(), port.isSemantic());
        }
        return port;
    }

    static EmbeddingPort select(boolean enabled, String mode, String baseUrl, String apiKey,
                                String model, int dimension, boolean sendDimensions,
                                boolean allowNoKey, int timeoutSeconds, int maxRetries) {
        String normalized = mode == null ? "auto" : mode.trim().toLowerCase(java.util.Locale.ROOT);
        if (!enabled || "disabled".equals(normalized)) {
            return new DisabledEmbeddingClient(dimension);
        }
        if ("hash".equals(normalized)) {
            return new HashEmbeddingClient(dimension);
        }
        boolean hasKey = apiKey != null && !apiKey.isBlank();
        if ("openai".equals(normalized) || "auto".equals(normalized)) {
            if (hasKey || allowNoKey) {
                return new OpenAiCompatibleEmbeddingAdapter(baseUrl, apiKey, model,
                        dimension, sendDimensions, timeoutSeconds, maxRetries);
            }
            return new DisabledEmbeddingClient(dimension);
        }
        log.warn("Unknown EMBEDDING_MODE={}; degrading to lexical retrieval", mode);
        return new DisabledEmbeddingClient(dimension);
    }

    @Bean
    public RetrievalSettings retrievalSettings(
            EmbeddingPort embeddingPort,
            @Value("${lexicon.vector.enabled:false}") boolean enabled,
            @Value("${lexicon.retrieval.top-k:5}") int topK,
            @Value("${lexicon.retrieval.keyword-weight:1.0}") double keywordWeight,
            @Value("${lexicon.retrieval.vector-weight:1.0}") double vectorWeight,
            @Value("${lexicon.retrieval.rrf-k:60}") int rrfK,
            @Value("${lexicon.vector.min-score:-1}") double minScore) {
        // min-score < 0 means "model default": provider embeddings and the
        // hash demo live on different score scales, so one hard-coded
        // floor would be wrong for one of them.
        double floor = minScore >= 0 ? minScore
                : (embeddingPort.isSemantic() ? 0.45 : 0.50);
        return new RetrievalSettings(enabled && embeddingPort.isAvailable(),
                topK, keywordWeight, vectorWeight, rrfK, floor);
    }
}
