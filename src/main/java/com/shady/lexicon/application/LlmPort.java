package com.shady.lexicon.application;

import java.util.ArrayList;
import java.util.List;

/**
 * Port to any LLM provider (OpenAI-compatible HTTP, Azure OpenAI, local vLLM...).
 * Implementations live in infrastructure.llm. The agent never depends on a vendor SDK.
 *
 * Stage 3 adds streaming: {@link #chatStream} has a default implementation
 * that chunks the blocking {@link #chat} result, so existing implementations
 * keep working unchanged; the mock and the OpenAI-compatible adapter override
 * it with real incremental delivery.
 */
public interface LlmPort {

    record Message(String role, String content) {
    }

    record ChatResult(String content, String model, int promptTokens, int completionTokens) {
    }

    /** Receives incremental answer text. Reasoning/thinking traces are
     *  never delivered here -- only user-visible answer content. */
    interface StreamHandler {
        void onDelta(String text);

        /** True when the client went away; implementations must stop
         *  producing (and abort any upstream request) promptly. */
        default boolean isCancelled() {
            return false;
        }
    }

    record StreamResult(String model, int promptTokens, int completionTokens,
                        String finishReason) {
    }

    /** Streaming failure with a stable machine-readable code for the SSE
     *  error event. {@code retryable} tells the client a later retry may
     *  succeed (429 / 5xx / timeout); it never triggers a replay of deltas
     *  already sent. */
    class StreamException extends RuntimeException {
        private final String code;
        private final boolean retryable;
        private final long retryAfterMillis;

        public StreamException(String code, String message, boolean retryable) {
            this(code, message, retryable, -1);
        }

        public StreamException(String code, String message, boolean retryable,
                               long retryAfterMillis) {
            super(message);
            this.code = code;
            this.retryable = retryable;
            this.retryAfterMillis = retryAfterMillis;
        }

        public String code() {
            return code;
        }

        public boolean retryable() {
            return retryable;
        }

        /** Provider Retry-After hint in millis, or -1 when absent. */
        public long retryAfterMillis() {
            return retryAfterMillis;
        }
    }

    /** The downstream client disconnected; stop silently, send nothing more. */
    class StreamCancelledException extends RuntimeException {
        public StreamCancelledException() {
            super("stream cancelled by client");
        }
    }

    ChatResult chat(List<Message> messages);

    /** True when a real provider is configured; false = offline stub mode. */
    boolean isConfigured();

    /** Mode label for stream metadata: "provider", "mock" or "offline". */
    default String mode() {
        return isConfigured() ? "provider" : "offline";
    }

    /**
     * Stream an answer incrementally. Default: run the blocking call and
     * chunk its content, checking cancellation between chunks.
     */
    default StreamResult chatStream(List<Message> messages, StreamHandler handler) {
        if (handler.isCancelled()) {
            throw new StreamCancelledException();
        }
        ChatResult result = chat(messages);
        for (String chunk : chunkText(result.content(), 32)) {
            if (handler.isCancelled()) {
                throw new StreamCancelledException();
            }
            handler.onDelta(chunk);
        }
        return new StreamResult(result.model(), result.promptTokens(),
                result.completionTokens(), "stop");
    }

    /**
     * Split text into chunks of at most {@code maxChars}, preferring to
     * break after a newline or space. Concatenating the chunks reproduces
     * the input exactly (asserted in tests for the mock stream).
     */
    static List<String> chunkText(String text, int maxChars) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return chunks;
        }
        int limit = Math.max(1, maxChars);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + limit, text.length());
            if (end < text.length()) {
                int cut = -1;
                for (int i = end - 1; i > start + limit / 2; i--) {
                    char c = text.charAt(i);
                    if (c == '\n' || c == ' ') {
                        cut = i + 1;
                        break;
                    }
                }
                if (cut > start) {
                    end = cut;
                }
            }
            chunks.add(text.substring(start, end));
            start = end;
        }
        return chunks;
    }
}
