package com.shady.lexicon;

import com.shady.lexicon.application.IntentRouter;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.domain.Intent;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import com.shady.lexicon.infrastructure.persistence.InMemorySeedDictionaryRepository;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 3 streaming orchestration: event order is always
 * evidence -> delta* -> done | error, the no-evidence guardrail streams
 * without calling the LLM, and client cancellation stops silently.
 */
class LexiconAgentServiceStreamTest {

    /** Records the event sequence exactly as a client would observe it. */
    static class RecordingSink implements LexiconAgentService.StreamSink {
        final List<String> events = new ArrayList<>();
        final StringBuilder text = new StringBuilder();
        List<DictionaryEntry> evidence;
        LexiconAgentService.StreamDone done;
        String errorCode;
        boolean errorRetryable;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        boolean cancelOnFirstDelta;

        @Override
        public void onEvidence(Intent intent, List<DictionaryEntry> ev) {
            events.add("evidence");
            evidence = ev;
        }

        @Override
        public void onDelta(String delta) {
            events.add("delta");
            text.append(delta);
            if (cancelOnFirstDelta) {
                cancelled.set(true);
            }
        }

        @Override
        public void onDone(LexiconAgentService.StreamDone d) {
            events.add("done");
            done = d;
        }

        @Override
        public void onError(String code, String message, boolean retryable) {
            events.add("error");
            errorCode = code;
            errorRetryable = retryable;
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private LexiconAgentService service(LlmPort llm) {
        return new LexiconAgentService(new IntentRouter(), new EnglishTokenizer(),
                new InMemorySeedDictionaryRepository(), llm);
    }

    @Test
    void mockStreamEmitsEvidenceThenDeltasThenDone() {
        RecordingSink sink = new RecordingSink();
        service(new MockLlmClient()).chatStream("serendipity 是什么意思？", sink);
        assertEquals("evidence", sink.events.get(0));
        assertEquals("done", sink.events.get(sink.events.size() - 1));
        assertTrue(sink.events.stream().filter("delta"::equals).count() > 1,
                "mock answer must arrive in multiple chunks: " + sink.events);
        assertFalse(sink.events.contains("error"));
        assertEquals(1, sink.evidence.size());
        assertEquals("serendipity", sink.evidence.get(0).headword());
        assertTrue(sink.text.toString().contains("serendipity"));
        assertEquals("mock", sink.done.mode());
        assertEquals("mock-lexicon", sink.done.model());
        assertEquals("stop", sink.done.finishReason());
    }

    @Test
    void unknownWordStreamsNotInDictionaryAndSkipsLlm() {
        AtomicInteger calls = new AtomicInteger();
        LlmPort counting = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                calls.incrementAndGet();
                return new ChatResult("invented definition", "fake", 0, 0);
            }

            @Override
            public StreamResult chatStream(List<Message> messages,
                                           StreamHandler handler) {
                calls.incrementAndGet();
                handler.onDelta("invented definition");
                return new StreamResult("fake", 0, 0, "stop");
            }

            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        RecordingSink sink = new RecordingSink();
        service(counting).chatStream("zzqxw 是什么意思", sink);
        assertEquals("evidence", sink.events.get(0));
        assertTrue(sink.evidence.isEmpty(), "evidence event carries empty list");
        assertEquals("done", sink.events.get(sink.events.size() - 1));
        assertTrue(sink.text.toString().contains("未收录"));
        assertFalse(sink.text.toString().contains("invented"));
        assertEquals("no-evidence", sink.done.mode());
        assertEquals("none (no evidence)", sink.done.model());
        assertEquals(0, calls.get(), "LLM must not be called without evidence");
    }

    @Test
    void providerFailureEmitsErrorAfterEvidenceAndNoDone() {
        LlmPort failing = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                throw new IllegalStateException("unused");
            }

            @Override
            public StreamResult chatStream(List<Message> messages,
                                           StreamHandler handler) {
                handler.onDelta("partial ");
                throw new StreamException("LLM_RATE_LIMITED",
                        "LLM provider rate limited the request (HTTP 429); retry later.",
                        true);
            }

            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        RecordingSink sink = new RecordingSink();
        service(failing).chatStream("serendipity 是什么意思？", sink);
        assertEquals(List.of("evidence", "delta", "error"), sink.events);
        assertEquals("LLM_RATE_LIMITED", sink.errorCode);
        assertTrue(sink.errorRetryable);
    }

    @Test
    void clientCancellationStopsSilentlyWithoutDoneOrError() {
        LlmPort twoChunks = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                throw new IllegalStateException("unused");
            }

            @Override
            public StreamResult chatStream(List<Message> messages,
                                           StreamHandler handler) {
                handler.onDelta("first");
                if (handler.isCancelled()) {
                    throw new StreamCancelledException();
                }
                handler.onDelta("second");
                return new StreamResult("fake", 0, 0, "stop");
            }

            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        RecordingSink sink = new RecordingSink();
        sink.cancelOnFirstDelta = true;
        service(twoChunks).chatStream("serendipity 是什么意思？", sink);
        assertEquals(List.of("evidence", "delta"), sink.events);
        assertEquals("first", sink.text.toString());
    }

    @Test
    void offlineStubStreamsSummaryWithoutLlm() {
        LlmPort offline = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                throw new AssertionError("offline stub must not call the LLM");
            }

            @Override
            public boolean isConfigured() {
                return false;
            }
        };
        RecordingSink sink = new RecordingSink();
        service(offline).chatStream("serendipity 是什么意思？", sink);
        assertEquals("evidence", sink.events.get(0));
        assertEquals("done", sink.events.get(sink.events.size() - 1));
        assertTrue(sink.text.toString().contains("serendipity"));
        assertEquals("offline", sink.done.mode());
        assertEquals("offline-stub", sink.done.model());
    }
}
