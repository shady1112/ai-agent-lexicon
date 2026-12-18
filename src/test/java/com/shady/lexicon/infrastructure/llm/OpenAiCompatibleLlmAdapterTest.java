package com.shady.lexicon.infrastructure.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
