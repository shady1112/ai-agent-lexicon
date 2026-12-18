package com.shady.lexicon.infrastructure.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shady.lexicon.application.LlmPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
 *
 * Stage 3 streaming ({@link #chatStream}) posts {@code stream=true} and
 * parses the provider's SSE increments. Thinking traces
 * ({@code reasoning_content} / {@code reasoning} deltas) are deliberately
 * dropped, never forwarded as answer text and not exposed as a separate
 * event. Retries apply only before the first delta is emitted -- replaying
 * a half-sent answer would duplicate text -- after that, failures surface
 * as a {@link StreamException} for the SSE error event. Client disconnect
 * is checked between upstream chunks; closing the response stream and
 * disconnecting aborts the upstream request.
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

    // ------------------------------------------------------------------
    // Stage 3: streaming chat completions (OpenAI-compatible SSE)
    // ------------------------------------------------------------------

    /** Request body for a streaming call; same model/messages/temperature/
     *  max_tokens configuration as the blocking call, plus stream flags.
     *  stream_options.include_usage asks the provider for a final usage
     *  chunk (DeepSeek/GLM/OpenAI support it); when a provider omits usage
     *  anyway, the done event reports zeros rather than an estimate. */
    static Map<String, Object> streamRequestBody(String model,
                                                 List<Message> messages,
                                                 int maxTokens) {
        return Map.of(
                "model", model,
                "messages", messages.stream()
                        .map(m -> Map.of("role", m.role(), "content", m.content()))
                        .toList(),
                "temperature", 0.2,
                "max_tokens", maxTokens,
                "stream", true,
                "stream_options", Map.of("include_usage", true));
    }

    /** Stable SSE error code for an upstream HTTP status. */
    static String errorCodeForStatus(int status) {
        if (status == 429) return "LLM_RATE_LIMITED";
        if (status == 401 || status == 403) return "LLM_AUTH_FAILED";
        if (status == 408) return "LLM_TIMEOUT";
        if (status >= 500) return "LLM_UPSTREAM_ERROR";
        return "LLM_UPSTREAM_REJECTED";
    }

    static String errorMessageForStatus(int status) {
        return switch (errorCodeForStatus(status)) {
            case "LLM_RATE_LIMITED" ->
                    "LLM provider rate limited the request (HTTP 429); retry later.";
            case "LLM_AUTH_FAILED" ->
                    "LLM provider rejected the configured credentials (HTTP "
                            + status + ").";
            case "LLM_TIMEOUT" ->
                    "LLM provider timed out (HTTP 408); please retry.";
            case "LLM_UPSTREAM_ERROR" ->
                    "LLM provider failed (HTTP " + status + "); please retry.";
            default ->
                    "LLM provider rejected the request (HTTP " + status + ").";
        };
    }

    @Override
    public StreamResult chatStream(List<Message> messages, StreamHandler handler) {
        if (!isConfigured()) {
            throw new StreamException("LLM_NOT_CONFIGURED",
                    "LLM is not configured (LLM_BASE_URL/LLM_API_KEY/LLM_MODEL)",
                    false);
        }
        final String bodyJson;
        try {
            bodyJson = mapper.writeValueAsString(
                    streamRequestBody(model, messages, maxTokens));
        } catch (IOException e) {
            throw new StreamException("INTERNAL_ERROR",
                    "Failed to build LLM streaming request.", false);
        }
        boolean[] anyDelta = {false};
        StreamHandler tracking = new StreamHandler() {
            @Override
            public void onDelta(String text) {
                anyDelta[0] = true;
                handler.onDelta(text);
            }

            @Override
            public boolean isCancelled() {
                return handler.isCancelled();
            }
        };
        for (int attempt = 0; ; attempt++) {
            if (handler.isCancelled()) {
                throw new StreamCancelledException();
            }
            try {
                return openAndConsume(bodyJson, tracking);
            } catch (StreamCancelledException e) {
                throw e;
            } catch (StreamException e) {
                // Retry only while nothing has been sent downstream.
                if (anyDelta[0] || !e.retryable() || attempt >= maxRetries) {
                    throw e;
                }
                sleep(e.retryAfterMillis() >= 0
                        ? e.retryAfterMillis()
                        : backoffMillis(attempt, null));
            }
        }
    }

    private StreamResult openAndConsume(String bodyJson, StreamHandler handler) {
        HttpURLConnection conn = null;
        try {
            String url = baseUrl.replaceAll("/+$", "") + "/chat/completions";
            conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10_000);
            // Read timeout = idle timeout between upstream chunks.
            conn.setReadTimeout(timeoutSeconds * 1000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "text/event-stream");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bodyJson.getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            if (status != 200) {
                drainQuietly(conn.getErrorStream());
                throw new StreamException(errorCodeForStatus(status),
                        errorMessageForStatus(status),
                        isRetryableStatus(status) || status == 408,
                        backoffMillis(0, conn.getHeaderField("Retry-After")));
            }
            // Closing this stream (completion, error or client disconnect)
            // aborts the upstream request; disconnect() in finally too.
            try (InputStream in = conn.getInputStream()) {
                return consumeSse(in, handler, mapper, model, maxTokens);
            }
        } catch (StreamException | StreamCancelledException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new StreamException("LLM_TIMEOUT",
                    "LLM provider did not send data within " + timeoutSeconds
                            + "s; please retry.", true);
        } catch (IOException e) {
            throw new StreamException("LLM_UPSTREAM_IO",
                    "Connection to the LLM provider failed; please retry.", true);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void drainQuietly(InputStream in) {
        if (in == null) return;
        try (in) {
            in.readNBytes(4096);
        } catch (IOException ignored) {
            // error path only; the status already carries the signal
        }
    }

    /**
     * Parse an OpenAI-compatible SSE stream, forwarding only answer-content
     * deltas. Handles comment/keepalive lines, multi-line {@code data:}
     * payloads (joined with newline per the SSE spec), arbitrary transport
     * chunk boundaries (line-based reading), a final usage chunk, an
     * in-band {@code error} object and the {@code [DONE]} terminator.
     * {@code reasoning_content} deltas are dropped by design. A stream that
     * produced reasoning but no content fails loudly, mirroring the
     * blocking path's empty-content guard.
     */
    static StreamResult consumeSse(InputStream in, StreamHandler handler,
                                   ObjectMapper mapper, String model,
                                   int maxTokens) throws IOException {
        class State {
            String resultModel = model;
            String finishReason = "stop";
            int promptTokens;
            int completionTokens;
            boolean sawContent;
            boolean sawDone;

            void dispatch(String payload) {
                if (payload.isBlank()) return;
                if ("[DONE]".equals(payload.trim())) {
                    sawDone = true;
                    return;
                }
                JsonNode root;
                try {
                    root = mapper.readTree(payload);
                } catch (IOException e) {
                    throw new StreamException("LLM_STREAM_PARSE_ERROR",
                            "LLM provider sent a malformed streaming chunk.",
                            false);
                }
                JsonNode error = root.path("error");
                if (!error.isMissingNode() && !error.isNull()) {
                    String detail = error.path("message").asText("");
                    throw new StreamException("LLM_UPSTREAM_ERROR",
                            "LLM provider reported a streaming error"
                                    + (detail.isBlank() ? "."
                                            : ": " + abbreviate(detail)),
                            true);
                }
                if (root.hasNonNull("model")) {
                    resultModel = root.path("model").asText(resultModel);
                }
                JsonNode usage = root.path("usage");
                if (usage.isObject()) {
                    promptTokens = usage.path("prompt_tokens").asInt(promptTokens);
                    completionTokens = usage.path("completion_tokens")
                            .asInt(completionTokens);
                }
                for (JsonNode choice : root.path("choices")) {
                    JsonNode delta = choice.path("delta");
                    // reasoning_content / reasoning: thinking trace, dropped.
                    String content = delta.path("content").asText("");
                    if (!content.isEmpty()) {
                        if (handler.isCancelled()) {
                            throw new StreamCancelledException();
                        }
                        sawContent = true;
                        handler.onDelta(content);
                    }
                    if (choice.hasNonNull("finish_reason")) {
                        finishReason = choice.path("finish_reason").asText("stop");
                    }
                }
            }
        }
        State state = new State();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder data = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (handler.isCancelled()) {
                throw new StreamCancelledException();
            }
            if (line.isEmpty()) {
                if (!data.isEmpty()) {
                    state.dispatch(data.toString());
                    data.setLength(0);
                    if (state.sawDone) break;
                }
            } else if (line.startsWith(":")) {
                // SSE comment / provider keepalive: ignore.
            } else if (line.startsWith("data:")) {
                String part = line.substring(5);
                if (part.startsWith(" ")) {
                    part = part.substring(1);
                }
                if (!data.isEmpty()) {
                    data.append('\n');
                }
                data.append(part);
            }
            // Other SSE fields (event:/id:/retry:) carry nothing we need.
        }
        if (!state.sawDone && !data.isEmpty()) {
            // Provider closed without a trailing blank line.
            state.dispatch(data.toString());
        }
        if (!state.sawContent) {
            throw new StreamException("LLM_EMPTY_CONTENT",
                    "LLM returned no answer content (finish_reason="
                            + state.finishReason + "); increase LLM_MAX_TOKENS"
                            + " (current " + maxTokens
                            + ") or disable the model's thinking mode",
                    false);
        }
        return new StreamResult(state.resultModel, state.promptTokens,
                state.completionTokens, state.finishReason);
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
