package com.shady.lexicon;

import com.shady.lexicon.api.AgentController;
import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.application.IntentRouter;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Stage 2 lemma-priority: ran/children return the lemma's rich entry. */
class AgentControllerTest {

    private static DictionaryEntry entry(String headword, int senses) {
        List<DictionaryEntry.Sense> list = java.util.stream.IntStream.range(0, senses)
                .mapToObj(i -> new DictionaryEntry.Sense("verb", "sense " + i, "义",
                        null, List.of(), List.of(), List.of()))
                .toList();
        return new DictionaryEntry(headword, headword, null, null, "ecdict", list);
    }

    private AgentController controller() {
        Map<String, DictionaryEntry> entries = Map.of(
                "ran", entry("ran", 1),       // thin inflected entry
                "run", entry("run", 5),       // rich lemma entry
                "children", entry("children", 1),
                "child", entry("child", 2));
        Map<String, String> forms = Map.of("ran", "run", "children", "child");
        DictionaryRepository repo = new DictionaryRepository() {
            @Override
            public Optional<DictionaryEntry> findByHeadword(String headword) {
                return Optional.ofNullable(entries.get(headword.toLowerCase()));
            }

            @Override
            public Optional<String> resolveLemma(String form) {
                return Optional.ofNullable(forms.get(form.toLowerCase()));
            }

            @Override
            public List<DictionaryEntry> keywordSearch(String query, int limit) {
                return List.of();
            }

            @Override
            public List<ScoredEntry> vectorSearch(float[] q, String model, int limit) {
                return List.of();
            }
        };
        LexiconAgentService agent = new LexiconAgentService(new IntentRouter(),
                new EnglishTokenizer(), repo, new MockLlmClient());
        return new AgentController(agent, repo);
    }

    @Test
    void inflectedFormReturnsLemmaEntryNotThinSelfEntry() {
        assertEquals("run", controller().lookup("ran").headword());
        assertEquals(5, controller().lookup("ran").senses().size());
        assertEquals("child", controller().lookup("children").headword());
        assertEquals("run", controller().lookup("run").headword());
    }

    @Test
    void unknownWordIs404() {
        assertThrows(ResponseStatusException.class,
                () -> controller().lookup("flibbertyzx"));
    }
}
