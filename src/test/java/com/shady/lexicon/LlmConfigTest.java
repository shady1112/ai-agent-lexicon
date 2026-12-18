package com.shady.lexicon;

import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.infrastructure.llm.LlmConfig;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import com.shady.lexicon.infrastructure.llm.OpenAiCompatibleLlmAdapter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmConfigTest {

    private final LlmConfig config = new LlmConfig();

    @Test
    void autoWithoutKeyUsesMock() {
        LlmPort llm = config.llmPort("auto", "https://api.deepseek.com", "",
                "deepseek-flash", 2048, 60, 2);
        assertInstanceOf(MockLlmClient.class, llm);
    }

    @Test
    void autoWithKeyUsesRealAdapter() {
        LlmPort llm = config.llmPort("auto", "https://api.deepseek.com", "test-key",
                "deepseek-flash", 2048, 60, 2);
        assertInstanceOf(OpenAiCompatibleLlmAdapter.class, llm);
        assertTrue(llm.isConfigured());
    }

    @Test
    void mockModeForcesMockEvenWithKey() {
        LlmPort llm = config.llmPort("mock", "https://api.deepseek.com", "test-key",
                "deepseek-flash", 2048, 60, 2);
        assertInstanceOf(MockLlmClient.class, llm);
    }

}
