package com.shady.lexicon.api;

import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.domain.DictionaryEntry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class AgentController {

    private final LexiconAgentService agent;
    private final DictionaryRepository repository;

    public AgentController(LexiconAgentService agent, DictionaryRepository repository) {
        this.agent = agent;
        this.repository = repository;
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

    /** Direct dictionary lookup (no LLM): fast path for exact headwords. */
    @GetMapping("/words/{word}")
    public DictionaryEntry lookup(@PathVariable String word) {
        return repository.findByHeadword(word)
                .or(() -> repository.resolveLemma(word).flatMap(repository::findByHeadword))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "word not found: " + word));
    }

    public record SearchRequest(@NotBlank @Size(max = 200) String query, Integer limit) {
    }

    /** Keyword search over definitions/examples (hybrid vector search in prod). */
    @PostMapping("/words/search")
    public List<DictionaryEntry> search(@Valid @RequestBody SearchRequest request) {
        int limit = request.limit() == null ? 10
                : Math.max(1, Math.min(request.limit(), 50));
        return repository.keywordSearch(request.query(), limit);
    }
}
