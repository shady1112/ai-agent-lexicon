package com.shady.lexicon.api;

import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.domain.Intent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/v1")
public class AgentController {

    private final LexiconAgentService agent;
    private final DictionaryRepository repository;
    private final Executor streamExecutor;
    private final long streamTimeoutMillis;

    public AgentController(LexiconAgentService agent, DictionaryRepository repository) {
        this(agent, repository, Executors.newVirtualThreadPerTaskExecutor(), 120_000);
    }

    @Autowired
    public AgentController(LexiconAgentService agent, DictionaryRepository repository,
                           @Value("${lexicon.stream.timeout-seconds:120}")
                           long streamTimeoutSeconds) {
        this(agent, repository, Executors.newVirtualThreadPerTaskExecutor(),
                Math.max(5, Math.min(streamTimeoutSeconds, 600)) * 1000);
    }

    AgentController(LexiconAgentService agent, DictionaryRepository repository,
                    Executor streamExecutor, long streamTimeoutMillis) {
        this.agent = agent;
        this.repository = repository;
        this.streamExecutor = streamExecutor;
        this.streamTimeoutMillis = streamTimeoutMillis;
    }

    public record ChatRequest(
            @NotBlank @Size(max = 2000) String message,
            String conversationId) {
    }

    public record ChatResponse(String intent, String answer, String model,
                               List<DictionaryEntry> evidence) {
    }

    /** Agent chat: intent routing + dictionary-grounded generation. */
    @PostMapping("/agent/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        LexiconAgentService.AgentReply reply = agent.chat(request.message());
        return new ChatResponse(reply.intent().name(), reply.answer(),
                reply.model(), reply.evidence());
    }

    // ------------------------------------------------------------------
    // Stage 3: streaming chat over Server-Sent Events.
    //   POST /api/v1/agent/chat/stream   (same body as /agent/chat)
    // Event order: evidence -> delta* -> done | error.
    // Validation/auth failures happen before the stream opens and keep the
    // usual JSON error shape; everything after that is an SSE event.
    // ------------------------------------------------------------------

    /** First event: retrieval evidence (empty + grounded=false means the
     *  dictionary has no match and no LLM was or will be called). */
    public record EvidenceEvent(String intent, boolean grounded,
                                List<DictionaryEntry> evidence) {
    }

    /** Incremental answer text; concatenating all deltas = full answer. */
    public record DeltaEvent(String text) {
    }

    public record Usage(int promptTokens, int completionTokens) {
    }

    /** Terminal success event. mode: provider | mock | offline | no-evidence.
     *  Usage is provider-reported and may be 0 when the provider omits it. */
    public record DoneEvent(String intent, String model, String mode,
                            Usage usage, String finishReason) {
    }

    /** Terminal failure event (no done follows). retryable = a later retry
     *  may succeed; deltas already sent are never replayed. */
    public record ErrorEvent(String code, String message, boolean retryable) {
    }

    @PostMapping(value = "/agent/chat/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chatStream(
            @Valid @RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(streamTimeoutMillis);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        // Client disconnect / emitter timeout flips the flag the service and
        // the LLM adapter poll between chunks; a failed send does the same.
        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> {
            cancelled.set(true);
            emitter.complete();
        });
        emitter.onError(e -> cancelled.set(true));
        streamExecutor.execute(() -> {
            try {
                agent.chatStream(request.message(), new LexiconAgentService.StreamSink() {
                    @Override
                    public void onEvidence(Intent intent,
                                           List<DictionaryEntry> evidence) {
                        send(emitter, cancelled, "evidence", new EvidenceEvent(
                                intent.name(), !evidence.isEmpty(), evidence));
                    }

                    @Override
                    public void onDelta(String text) {
                        send(emitter, cancelled, "delta", new DeltaEvent(text));
                    }

                    @Override
                    public void onDone(LexiconAgentService.StreamDone done) {
                        send(emitter, cancelled, "done", new DoneEvent(
                                done.intent().name(), done.model(), done.mode(),
                                new Usage(done.promptTokens(), done.completionTokens()),
                                done.finishReason()));
                    }

                    @Override
                    public void onError(String code, String message,
                                        boolean retryable) {
                        send(emitter, cancelled, "error",
                                new ErrorEvent(code, message, retryable));
                    }

                    @Override
                    public boolean isCancelled() {
                        return cancelled.get();
                    }
                });
                if (!cancelled.get()) {
                    emitter.complete();
                }
            } catch (RuntimeException e) {
                if (!cancelled.get()) {
                    emitter.completeWithError(e);
                }
            }
        });
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                // Disable proxy buffering so deltas flush immediately.
                .header("X-Accel-Buffering", "no")
                // Explicit UTF-8: answer deltas are often Chinese, and the
                // bare text/event-stream type leaves charset to guesswork.
                .contentType(new MediaType("text", "event-stream",
                        java.nio.charset.StandardCharsets.UTF_8))
                .body(emitter);
    }

    private void send(SseEmitter emitter, AtomicBoolean cancelled,
                      String event, Object data) {
        if (cancelled.get()) {
            throw new LlmPort.StreamCancelledException();
        }
        try {
            emitter.send(SseEmitter.event().name(event)
                    .data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // Broken pipe = client went away: stop the service and let the
            // adapter abort the upstream request.
            cancelled.set(true);
            throw new LlmPort.StreamCancelledException();
        }
    }

    /**
     * Direct dictionary lookup (no LLM): fast path for exact headwords.
     * Lemma-priority (stage 2): an inflected form with its own thin entry
     * (ran, children) resolves to the lemma's rich entry first; the exact
     * entry is the fallback when the lemma has no entry.
     */
    @GetMapping("/words/{word}")
    public DictionaryEntry lookup(@PathVariable String word) {
        return repository.resolveLemma(word)
                .filter(lemma -> !lemma.equalsIgnoreCase(word))
                .flatMap(repository::findByHeadword)
                .or(() -> repository.findByHeadword(word))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "word not found: " + word));
    }

    public record SearchRequest(@NotBlank @Size(max = 200) String query, Integer limit) {
    }

    /**
     * Descriptive search over definitions/examples: lexical (FTS/trigram)
     * plus vector recall fused with RRF when vector retrieval is enabled;
     * pure lexical otherwise (stage-1 behaviour).
     */
    @PostMapping("/words/search")
    public List<DictionaryEntry> search(@Valid @RequestBody SearchRequest request) {
        int limit = request.limit() == null ? 10
                : Math.max(1, Math.min(request.limit(), 50));
        return agent.hybridSearch(request.query(), limit);
    }
}
