package com.shady.lexicon.infrastructure.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shady.lexicon.application.LlmPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible chat-completions adapter. Default provider is DeepSeek
 * (https://api.deepseek.com, model deepseek-flash, verified 2026-12-18);
 * Zhipu GLM (https://open.bigmodel.cn/api/paas/v4, glm-4.7-flash) and Qwen
 * work by changing LLM_BASE_URL / LLM_MODEL. No vendor SDK lock-in.
 *
 * Resilience is implemented here, not via annotations: this bean is created
 * with {@code new} in LlmConfig, so AOP-based @Retry/@CircuitBreaker would
 * silently not apply. Retries cover HTTP 429 (rate limit, honours
 * Retry-After) and 5xx / IO failures with exponential backoff.
 */
public class OpenAiCompatibleLlmAdapter implements LlmPort {

    /** Default output budget. Reasoning/thinking models (verified with
     *  glm-4.7-flash and deepseek-flash on 2026-12-18) spend completion
     *  tokens on their thinking trace first; too small a cap yields
     *  empty content. */
    static final int DEFAULT_MAX_TOKENS = 2048;

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int maxTokens;
    private final int timeoutSeconds;
    private final int maxRetries;
    private final ObjectMapper mapper = new ObjectMapper();

    public OpenAiCompatibleLlmAdapter(String baseUrl, String apiKey, String model,
                                      int maxTokens) {
        this(baseUrl, apiKey, model, maxTokens, 60, 2);
    }

    public OpenAiCompatibleLlmAdapter(String baseUrl, String apiKey, String model,
                                      int maxTokens, int timeoutSeconds, int maxRetries) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.maxTokens = normalizeMaxTokens(maxTokens);
        this.timeoutSeconds = timeoutSeconds <= 0 ? 60 : timeoutSeconds;
        this.maxRetries = Math.max(0, Math.min(maxRetries, 5));
    }

    static int normalizeMaxTokens(int maxTokens) {
        if (maxTokens <= 0) {
            return DEFAULT_MAX_TOKENS;
        }
        return Math.min(maxTokens, 8192);
    }

    /** Backoff before retry {@code attempt} (0-based): 500ms, 1s, 2s... capped. */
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

    static boolean isRetryableStatus(int status) {
        return status == 429 || status >= 500;
    }

    @Override
    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.isBlank()
                && apiKey != null && !apiKey.isBlank()
                && model != null && !model.isBlank();
    }

    @Override
    public ChatResult chat(List<Message> messages) {
        if (!isConfigured()) {
            throw new IllegalStateException(
                    "LLM is not configured (LLM_BASE_URL/LLM_API_KEY/LLM_MODEL)");
        }
        Map<String, Object> body = Map.of(
                "model", model,
                "messages", messages.stream()
                        .map(m -> Map.of("role", m.role(), "content", m.content()))
                        .toList(),
                "temperature", 0.2,
                "max_tokens", maxTokens);
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                Response response = post(body);
                if (response.status() == 200) {
                    return parse(response.body());
                }
                lastFailure = new IllegalStateException(
                        "LLM provider returned HTTP " + response.status()
                                + ": " + abbreviate(response.body()));
                if (!isRetryableStatus(response.status()) || attempt == maxRetries) {
                    throw lastFailure;
                }
                sleep(backoffMillis(attempt, response.retryAfter()));
            } catch (IllegalStateException e) {
                throw e;
            } catch (RuntimeException e) {
                // IO / timeout failures from RestClient land here.
                lastFailure = e;
                if (attempt == maxRetries) throw e;
                sleep(backoffMillis(attempt, null));
            }
        }
        throw lastFailure == null
                ? new IllegalStateException("LLM call failed") : lastFailure;
    }

    private record Response(int status, String body, String retryAfter) {
    }

    private Response post(Map<String, Object> body) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build()
                .post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + apiKey)
                .body(body)
                .exchange((request, response) -> new Response(
                        response.getStatusCode().value(),
                        new String(response.getBody().readAllBytes(),
                                java.nio.charset.StandardCharsets.UTF_8),
                        response.getHeaders().getFirst("Retry-After")));
    }

    private ChatResult parse(String raw) {
        try {
            JsonNode root = mapper.readTree(raw);
            JsonNode choice = root.path("choices").path(0);
            String content = choice.path("message").path("content").asText("");
            if (content.isBlank()) {
                // Never return an empty answer silently: a thinking model
                // that exhausted max_tokens on its trace lands here.
                throw new IllegalStateException(
                        "LLM returned empty content (finish_reason="
                                + choice.path("finish_reason").asText("unknown")
                                + "); increase LLM_MAX_TOKENS (current " + maxTokens
                                + ") or disable the model's thinking mode");
            }
            JsonNode usage = root.path("usage");
            return new ChatResult(content, model,
                    usage.path("prompt_tokens").asInt(0),
                    usage.path("completion_tokens").asInt(0));
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse LLM response", e);
        }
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
            throw new IllegalStateException("interrupted during LLM retry backoff", e);
        }
    }
}
