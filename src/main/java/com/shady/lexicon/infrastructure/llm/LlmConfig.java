package com.shady.lexicon.infrastructure.llm;

import com.shady.lexicon.application.LlmPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Selects the LLM implementation:
 *   LLM_MODE=mock   -> always MockLlmClient (offline, no key)
 *   LLM_MODE=openai -> always the OpenAI-compatible adapter
 *   LLM_MODE=auto   -> adapter when base-url/api-key/model are all set,
 *                      otherwise MockLlmClient so the app runs key-free.
 */
@Configuration
public class LlmConfig {

    @Bean
    public LlmPort llmPort(
            @Value("${lexicon.llm.mode:auto}") String mode,
            @Value("${lexicon.llm.base-url:}") String baseUrl,
            @Value("${lexicon.llm.api-key:}") String apiKey,
            @Value("${lexicon.llm.model:}") String model,
            @Value("${lexicon.llm.max-tokens:2048}") int maxTokens,
            @Value("${lexicon.llm.timeout-seconds:60}") int timeoutSeconds,
            @Value("${lexicon.llm.max-retries:2}") int maxRetries) {
        boolean configured = !baseUrl.isBlank() && !apiKey.isBlank() && !model.isBlank();
        if ("mock".equalsIgnoreCase(mode) || ("auto".equalsIgnoreCase(mode) && !configured)) {
            return new MockLlmClient();
        }
        return new OpenAiCompatibleLlmAdapter(baseUrl, apiKey, model, maxTokens,
                timeoutSeconds, maxRetries);
    }
}
