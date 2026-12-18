package com.shady.lexicon.infrastructure.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shady.lexicon.application.LlmPort;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleLlmAdapterTest {

    @Test
    void maxTokensDefaultsWhenUnsetOrInvalid() {
        // Thinking models spend the budget on their trace first; a missing
        // or non-positive cap must not starve the actual answer.
        assertEquals(2048, OpenAiCompatibleLlmAdapter.normalizeMaxTokens(0));
        assertEquals(2048, OpenAiCompatibleLlmAdapter.normalizeMaxTokens(-1));
    }

    @Test
    void retryPolicyCoversRateLimitAndServerErrors() {
        assertTrue(OpenAiCompatibleLlmAdapter.isRetryableStatus(429));
        assertTrue(OpenAiCompatibleLlmAdapter.isRetryableStatus(503));
        assertFalse(OpenAiCompatibleLlmAdapter.isRetryableStatus(400));
        assertFalse(OpenAiCompatibleLlmAdapter.isRetryableStatus(401));
        assertEquals(500, OpenAiCompatibleLlmAdapter.backoffMillis(0, null));
        assertEquals(1000, OpenAiCompatibleLlmAdapter.backoffMillis(1, null));
        assertEquals(3000, OpenAiCompatibleLlmAdapter.backoffMillis(0, "3"));
        assertEquals(30_000, OpenAiCompatibleLlmAdapter.backoffMillis(0, "999"));
    }

    @Test
    void maxTokensHonouredAndClamped() {
        assertEquals(512, OpenAiCompatibleLlmAdapter.normalizeMaxTokens(512));
        assertEquals(8192, OpenAiCompatibleLlmAdapter.normalizeMaxTokens(100_000));
    }

    // ---- Stage 3: upstream SSE increment parsing ----

    private static class CollectingHandler implements LlmPort.StreamHandler {
        final List<String> deltas = new ArrayList<>();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        boolean cancelOnFirstDelta;

        @Override
        public void onDelta(String text) {
            deltas.add(text);
            if (cancelOnFirstDelta) {
                cancelled.set(true);
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        String text() {
            return String.join("", deltas);
        }
    }

    private LlmPort.StreamResult consume(String sse, CollectingHandler handler)
            throws IOException {
        return OpenAiCompatibleLlmAdapter.consumeSse(
                new ByteArrayInputStream(sse.getBytes(StandardCharsets.UTF_8)),
                handler, new ObjectMapper(), "deepseek-flash", 2048);
    }

    @Test
    void streamRequestBodyCarriesStreamFlagsAndSharedConfig() {
        Map<String, Object> body = OpenAiCompatibleLlmAdapter.streamRequestBody(
                "deepseek-flash",
                List.of(new LlmPort.Message("user", "ran 是什么意思")), 2048);
        assertEquals(Boolean.TRUE, body.get("stream"));
        assertEquals(2048, body.get("max_tokens"));
        assertEquals(Map.of("include_usage", true), body.get("stream_options"));
        assertEquals("deepseek-flash", body.get("model"));
    }

    @Test
    void reasoningDeltasAreDroppedContentAndUsageKept() throws IOException {
        String sse = """
                data: {"model":"deepseek-flash","choices":[{"delta":{"reasoning_content":"thinking about ran"},"finish_reason":null}]}

                data: {"choices":[{"delta":{"content":"ran 是 run "},"finish_reason":null}]}

                data: {"choices":[{"delta":{"content":"的过去式。"},"finish_reason":"stop"}]}

                data: {"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":45}}

                data: [DONE]

                """;
        CollectingHandler handler = new CollectingHandler();
        LlmPort.StreamResult result = consume(sse, handler);
        assertEquals("ran 是 run 的过去式。", handler.text());
        assertFalse(handler.text().contains("thinking"),
                "reasoning_content must never reach the client as answer text");
        assertEquals(120, result.promptTokens());
        assertEquals(45, result.completionTokens());
        assertEquals("stop", result.finishReason());
        assertEquals("deepseek-flash", result.model());
    }

    @Test
    void multiLineDataKeepaliveAndTransportChunkBoundaries() throws IOException {
        // One JSON payload split across two data: lines (SSE spec joins them
        // with a newline), a comment keepalive, and an InputStream that
        // dribbles 3 bytes per read to simulate half-packets.
        String sse = ": keepalive\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"hello \"},\n"
                + "data: \"finish_reason\":null}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"world\"},"
                + "\"finish_reason\":\"stop\"}]}\n\n"
                + "data: [DONE]\n\n";
        byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
        InputStream trickle = new InputStream() {
            private int pos;

            @Override
            public int read() {
                return pos < bytes.length ? bytes[pos++] & 0xFF : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (pos >= bytes.length) return -1;
                int n = Math.min(Math.min(len, 3), bytes.length - pos);
                System.arraycopy(bytes, pos, b, off, n);
                pos += n;
                return n;
            }
        };
        CollectingHandler handler = new CollectingHandler();
        LlmPort.StreamResult result = OpenAiCompatibleLlmAdapter.consumeSse(
                trickle, handler, new ObjectMapper(), "glm-4.7-flash", 2048);
        assertEquals("hello world", handler.text());
        assertEquals("stop", result.finishReason());
    }

    @Test
    void reasoningOnlyStreamFailsLoudlyInsteadOfEmptyAnswer() {
        String sse = """
                data: {"choices":[{"delta":{"reasoning_content":"only thinking"},"finish_reason":"length"}]}

                data: [DONE]

                """;
        CollectingHandler handler = new CollectingHandler();
        LlmPort.StreamException e = assertThrows(LlmPort.StreamException.class,
                () -> consume(sse, handler));
        assertEquals("LLM_EMPTY_CONTENT", e.code());
        assertTrue(handler.deltas.isEmpty());
    }

    @Test
    void inBandErrorObjectBecomesStreamException() {
        String sse = """
                data: {"choices":[{"delta":{"content":"partial"},"finish_reason":null}]}

                data: {"error":{"message":"upstream overloaded"}}

                """;
        CollectingHandler handler = new CollectingHandler();
        LlmPort.StreamException e = assertThrows(LlmPort.StreamException.class,
                () -> consume(sse, handler));
        assertEquals("LLM_UPSTREAM_ERROR", e.code());
        assertTrue(e.retryable());
        assertEquals("partial", handler.text());
    }

    @Test
    void cancellationStopsParsingBetweenChunks() {
        String sse = """
                data: {"choices":[{"delta":{"content":"first"},"finish_reason":null}]}

                data: {"choices":[{"delta":{"content":"second"},"finish_reason":"stop"}]}

                data: [DONE]

                """;
        CollectingHandler handler = new CollectingHandler();
        handler.cancelOnFirstDelta = true;
        assertThrows(LlmPort.StreamCancelledException.class,
                () -> consume(sse, handler));
        assertEquals(List.of("first"), handler.deltas);
    }

    @Test
    void streamErrorCodesMapFromHttpStatus() {
        assertEquals("LLM_RATE_LIMITED",
                OpenAiCompatibleLlmAdapter.errorCodeForStatus(429));
        assertEquals("LLM_UPSTREAM_ERROR",
                OpenAiCompatibleLlmAdapter.errorCodeForStatus(503));
        assertEquals("LLM_AUTH_FAILED",
                OpenAiCompatibleLlmAdapter.errorCodeForStatus(401));
        assertEquals("LLM_TIMEOUT",
                OpenAiCompatibleLlmAdapter.errorCodeForStatus(408));
        assertEquals("LLM_UPSTREAM_REJECTED",
                OpenAiCompatibleLlmAdapter.errorCodeForStatus(400));
    }
}
