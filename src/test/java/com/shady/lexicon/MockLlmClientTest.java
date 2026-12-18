package com.shady.lexicon;

import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockLlmClientTest {

    private final MockLlmClient mock = new MockLlmClient();

    @Test
    void rendersEvidenceWithoutNetwork() {
        LlmPort.ChatResult r = mock.chat(List.of(
                new LlmPort.Message("system", "sys"),
                new LlmPort.Message("user",
                        "Intent: LOOKUP\nQuestion: serendipity\n\nDictionary evidence:\n"
                                + "[serendipity] source=wiktextract\n"
                                + "- (noun) the luck of finding something valuable by chance\n")));
        assertEquals("mock-lexicon", r.model());
        assertTrue(r.content().contains("serendipity"));
        assertTrue(r.content().contains("Mock"));
    }

    @Test
    void handlesNoEvidence() {
        LlmPort.ChatResult r = mock.chat(List.of(
                new LlmPort.Message("user", "Dictionary evidence:\n(no evidence retrieved)\n")));
        assertTrue(r.content().contains("未检索到"));
    }
}
