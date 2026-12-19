package com.shady.lexicon.infrastructure.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shady.lexicon.application.EmbeddingPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * OpenAI-compatible /embeddings adapter (stage 2).
 *
 * Default provider: SiliconFlow BAAI/bge-m3 at
 * https://api.siliconflow.cn/v1 (free tier, rate-limited; live-verified
 * 2026-12-19: 1024 dims, sane cross-lingual cosine ordering, first call
 * 40.5s -- likely cold start, hence the 60s default timeout). bge-m3
 * does NOT accept the `dimensions` parameter (SiliconFlow supports it
 * only on Qwen3 models), so EMBEDDING_SEND_DIMENSIONS defaults to false.
 * Alternative: Zhipu embedding-3 at https://open.bigmodel.cn/api/paas/v4
 * supports `dimensions` (256/512/1024/2048, default 2048), batches of up
 * to 64 texts, ~CNY 0.5 per million tokens; embedding there is paid even
 * though GLM Flash chat is free -- a zero-balance account gets HTTP 429
 * code 1113 (verified live 2026-12-18), which is not retried; enable it
 * with EMBEDDING_SEND_DIMENSIONS=true. The same adapter also serves a
 * local model server with no key, e.g. Ollama + bge-m3 (1024 dims) at
 * http://localhost:11434/v1. DeepSeek has no embedding endpoint, so this
 * is deliberately a separate provider from the chat LLM.
 *
 * Dimension is validated on every response: a mismatch against the
 * sense_embedding column would otherwise surface as a database error at
 * query time. Retries mirror the LLM adapter (429/5xx, Retry-After,
 * exponential backoff) because this bean is also created with `new`, so
 * annotation-based retry would silently not apply.
 */
public class OpenAiCompatibleEmbeddingAdapter implements EmbeddingPort {

    /** Batch ceiling per request; stay comfortably under provider limits. */
    static final int MAX_BATCH = 32;

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int dimension;
    private final boolean sendDimensions;
    private final int timeoutSeconds;
    private final int maxRetries;
    private final ObjectMapper mapper = new ObjectMapper();

    public OpenAiCompatibleEmbeddingAdapter(String baseUrl, String apiKey, String model,
                                            int dimension, boolean sendDimensions,
                                            int timeoutSeconds, int maxRetries) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model == null ? "" : model;
        this.dimension = dimension <= 0 ? 1024 : dimension;
        this.sendDimensions = sendDimensions;
        this.timeoutSeconds = timeoutSeconds <= 0 ? 60 : timeoutSeconds;
        this.maxRetries = Math.max(0, Math.min(maxRetries, 5));
    }

    @Override
    public boolean isAvailable() {
        // apiKey may be empty for a local model server; EmbeddingConfig
        // decides whether keyless operation is acceptable (allow-no-key).
        return !baseUrl.isBlank() && !model.isBlank();
    }

    @Override
    public String modelName() {
        return model;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public boolean isSemantic() {
        return true;
    }

    @Override
    public Optional<float[]> embedQuery(String text) {
        if (!isAvailable() || text == null || text.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(embedAll(List.of(text)).get(0));
    }

    @Override
    public List<float[]> embedAll(List<String> texts) {
        if (!isAvailable()) {
            throw new IllegalStateException(
                    "Embedding provider is not configured (EMBEDDING_BASE_URL/EMBEDDING_MODEL)");
        }
        List<float[]> out = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i += MAX_BATCH) {
            List<String> chunk = texts.subList(i, Math.min(texts.size(), i + MAX_BATCH));
            out.addAll(embedChunk(chunk));
        }
        return out;
    }

    Map<String, Object> requestBody(List<String> texts) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("input", texts);
        if (sendDimensions) {
            body.put("dimensions", dimension);
        }
        return body;
    }

    private List<float[]> embedChunk(List<String> texts) {
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                Response response = post(requestBody(texts));
                if (response.status() == 200) {
                    return parse(response.body(), texts.size(), dimension);
                }
                lastFailure = new IllegalStateException(
                        "Embedding provider returned HTTP " + response.status()
                                + ": " + abbreviate(response.body()));
                if (!isRetryable(response.status(), response.body()) || attempt == maxRetries) {
                    throw lastFailure;
                }
                sleep(backoffMillis(attempt, response.retryAfter()));
            } catch (IllegalStateException e) {
                throw e;
            } catch (RuntimeException e) {
                lastFailure = e;
                if (attempt == maxRetries) throw e;
                sleep(backoffMillis(attempt, null));
            }
        }
        throw lastFailure == null
                ? new IllegalStateException("embedding call failed") : lastFailure;
    }

    /** Parse + order + dimension-check an /embeddings response. */
    List<float[]> parse(String raw, int expectedCount, int expectedDimension) {
        try {
            JsonNode data = mapper.readTree(raw).path("data");
            if (!data.isArray() || data.size() != expectedCount) {
                throw new IllegalStateException("Embedding response has "
                        + (data.isArray() ? data.size() : "no") + " items, expected "
                        + expectedCount);
            }
            List<JsonNode> items = new ArrayList<>();
            data.forEach(items::add);
            items.sort(Comparator.comparingInt(n -> n.path("index").asInt(0)));
            List<float[]> out = new ArrayList<>(expectedCount);
            for (JsonNode item : items) {
                JsonNode vec = item.path("embedding");
                if (!vec.isArray() || vec.size() != expectedDimension) {
                    throw new IllegalStateException("Embedding dimension "
                            + (vec.isArray() ? vec.size() : "missing") + " != configured "
                            + expectedDimension
                            + "; check EMBEDDING_DIMENSION and the sense_embedding column");
                }
                float[] values = new float[expectedDimension];
                for (int i = 0; i < expectedDimension; i++) {
                    values[i] = (float) vec.get(i).asDouble();
                }
                out.add(values);
            }
            return out;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse embedding response", e);
        }
    }

    static boolean isRetryableStatus(int status) {
        return status == 429 || status >= 500;
    }

    /**
     * Zhipu reports an empty balance as HTTP 429 with error code 1113
     * ("insufficient balance or no resource pack", verified live
     * 2026-12-18). Retrying cannot fix billing, so fail fast and let the
     * caller degrade to lexical retrieval with the provider message
     * visible. Genuine rate limits (e.g. code 1305) stay retryable.
     */
    static boolean isRetryable(int status, String body) {
        if (!isRetryableStatus(status)) return false;
        return status != 429 || body == null || !body.contains("\"1113\"");
    }

    static long backoffMillis(int attempt, String retryAfterHeader) {
        if (retryAfterHeader != null) {
            try {
                long seconds = Long.parseLong(retryAfterHeader.trim());
                if (seconds >= 0) return Math.min(seconds * 1000, 30_000);
            } catch (NumberFormatException ignored) {
                // fall through to exponential backoff
            }
        }
        return Math.min(500L << attempt, 8_000L);
    }

    private record Response(int status, String body, String retryAfter) {
    }

    private Response post(Map<String, Object> body) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        RestClient.Builder builder = RestClient.builder().baseUrl(baseUrl)
                .requestFactory(factory);
        return builder.build()
                .post()
                .uri("/embeddings")
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers -> {
                    if (!apiKey.isBlank()) {
                        headers.setBearerAuth(apiKey);
                    }
                })
                .body(body)
                .exchange((request, response) -> new Response(
                        response.getStatusCode().value(),
                        new String(response.getBody().readAllBytes(),
                                java.nio.charset.StandardCharsets.UTF_8),
                        response.getHeaders().getFirst("Retry-After")));
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() <= 300 ? s : s.substring(0, 300) + "...";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted during embedding retry backoff", e);
        }
    }
}
