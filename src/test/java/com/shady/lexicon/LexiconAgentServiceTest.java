package com.shady.lexicon;

import com.shady.lexicon.application.IntentRouter;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import com.shady.lexicon.infrastructure.persistence.InMemorySeedDictionaryRepository;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LexiconAgentServiceTest {

    private LexiconAgentService service(LlmPort llm) {
        return new LexiconAgentService(new IntentRouter(), new EnglishTokenizer(),
                new InMemorySeedDictionaryRepository(), llm);
    }

    @Test
    void lookupAnswersFromSeedEvidence() {
        LexiconAgentService.AgentReply reply =
                service(new MockLlmClient()).chat("serendipity 是什么意思？");
        assertEquals(1, reply.evidence().size());
        assertEquals("serendipity", reply.evidence().get(0).headword());
        assertTrue(reply.answer().contains("serendipity"));
        assertTrue(reply.answer().contains("seed-demo"));
    }

    @Test
    void inflectedFormHitsLemmaEntry() {
        LexiconAgentService.AgentReply reply =
                service(new MockLlmClient()).chat("ran 是什么意思");
        assertFalse(reply.evidence().isEmpty());
        assertEquals("run", reply.evidence().get(0).headword());
    }

    @Test
    void promptCarriesFormResolutionEvidence() {
        StringBuilder captured = new StringBuilder();
        LlmPort capturing = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                messages.forEach(m -> captured.append(m.content()).append("\n"));
                return new ChatResult("ok", "fake", 0, 0);
            }

            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        service(capturing).chat("ran 是什么意思");
        assertTrue(captured.toString()
                .contains("Form resolution: ran is an inflected form of run"));
        assertTrue(captured.toString().contains("[run] source=seed-demo"));
    }

    @Test
    void unknownWordSaysNotInDictionaryAndSkipsLlm() {
        AtomicInteger calls = new AtomicInteger();
        LlmPort counting = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                calls.incrementAndGet();
                return new ChatResult("invented definition", "fake", 0, 0);
            }

            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        LexiconAgentService.AgentReply reply = service(counting).chat("zzqxw 是什么意思");
        assertTrue(reply.evidence().isEmpty());
        assertTrue(reply.answer().contains("未收录"));
        assertFalse(reply.answer().contains("invented"));
        assertEquals(0, calls.get(), "LLM must not be called without evidence");
    }
}
