package com.shady.lexicon.application;

import java.util.List;

/**
 * Port to any LLM provider (OpenAI-compatible HTTP, Azure OpenAI, local vLLM...).
 * Implementations live in infrastructure.llm. The agent never depends on a vendor SDK.
 */
public interface LlmPort {

    record Message(String role, String content) {
    }

    record ChatResult(String content, String model, int promptTokens, int completionTokens) {
    }

    ChatResult chat(List<Message> messages);

    /** True when a real provider is configured; false = offline stub mode. */
    boolean isConfigured();
}
