package com.shady.lexicon;

import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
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

    @Test
    void streamChunksConcatenateToBlockingAnswer() {
        List<LlmPort.Message> messages = List.of(
                new LlmPort.Message("user",
                        "Dictionary evidence:\n[serendipity] source=seed-demo\n"
                                + "- (noun) the luck of finding something valuable by chance\n"));
        List<String> chunks = new ArrayList<>();
        LlmPort.StreamResult result = mock.chatStream(messages, chunks::add);
        assertTrue(chunks.size() > 1, "mock stream must emit multiple chunks");
        assertEquals(mock.chat(messages).content(), String.join("", chunks));
        assertEquals("mock-lexicon", result.model());
        assertEquals("mock", mock.mode());
    }

    @Test
    void chunkTextPreservesTextExactly() {
        String text = "第一行 serendipity 是什么意思？\n第二行 with some English words here。";
        assertEquals(text, String.join("", LlmPort.chunkText(text, 8)));
        assertTrue(LlmPort.chunkText("", 8).isEmpty());
    }
}
