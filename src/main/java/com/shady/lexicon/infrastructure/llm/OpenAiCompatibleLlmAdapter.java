package com.shady.lexicon.infrastructure.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shady.lexicon.application.LlmPort;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible chat-completions adapter. Works with OpenAI, Azure OpenAI
 * (compatible endpoint), DeepSeek, Qwen, local vLLM/Ollama gateways, etc.
 * Configure via LLM_BASE_URL / LLM_API_KEY / LLM_MODEL. No vendor SDK lock-in.
 * Streaming (SSE) variant: see docs/AI-AGENT-DESIGN.md section on LLM access.
 */
@Component
public class OpenAiCompatibleLlmAdapter implements LlmPort {

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final ObjectMapper mapper = new ObjectMapper();

    public OpenAiCompatibleLlmAdapter(
            @Value("${lexicon.llm.base-url:}") String baseUrl,
            @Value("${lexicon.llm.api-key:}") String apiKey,
            @Value("${lexicon.llm.model:}") String model) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override
    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.isBlank()
                && apiKey != null && !apiKey.isBlank()
                && model != null && !model.isBlank();
    }

    @Override
    @CircuitBreaker(name = "llm")
    @Retry(name = "llm")
    public ChatResult chat(List<Message> messages) {
        if (!isConfigured()) {
            throw new IllegalStateException("LLM is not configured (LLM_BASE_URL/LLM_API_KEY/LLM_MODEL)");
        }
        Map<String, Object> body = Map.of(
                "model", model,
                "messages", messages.stream()
                        .map(m -> Map.of("role", m.role(), "content", m.content()))
                        .toList(),
                "temperature", 0.2);
        String raw = RestClient.create(baseUrl).post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + apiKey)
                .body(body)
                .retrieve()
                .body(String.class);
        try {
            JsonNode root = mapper.readTree(raw);
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            JsonNode usage = root.path("usage");
            return new ChatResult(content, model,
                    usage.path("prompt_tokens").asInt(0),
                    usage.path("completion_tokens").asInt(0));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse LLM response", e);
        }
    }
}
