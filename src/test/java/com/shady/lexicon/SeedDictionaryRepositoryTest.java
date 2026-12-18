package com.shady.lexicon;

import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.infrastructure.persistence.InMemorySeedDictionaryRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeedDictionaryRepositoryTest {

    private final InMemorySeedDictionaryRepository repo =
            new InMemorySeedDictionaryRepository();

    @Test
    void exactLookupReturnsSensesWithSource() {
        Optional<DictionaryEntry> e = repo.findByHeadword("Serendipity");
        assertTrue(e.isPresent());
        assertEquals("seed-demo", e.get().sourceCode());
        assertFalse(e.get().senses().isEmpty());
        assertTrue(e.get().senses().get(0).definitionZh().contains("机缘"));
    }

    @Test
    void inflectedFormsResolveToLemma() {
        assertEquals(Optional.of("run"), repo.resolveLemma("ran"));
        assertEquals(Optional.of("child"), repo.resolveLemma("children"));
        assertEquals(Optional.of("study"), repo.resolveLemma("studies"));
        assertTrue(repo.findByHeadword(repo.resolveLemma("ran").orElseThrow()).isPresent());
    }

    @Test
    void keywordSearchFindsByDefinition() {
        List<DictionaryEntry> hits = repo.keywordSearch("recover quickly difficulties", 5);
        assertFalse(hits.isEmpty());
        assertEquals("resilient", hits.get(0).headword());
    }

    @Test
    void unknownWordIsEmptyNotInvented() {
        assertTrue(repo.findByHeadword("zzqxw").isEmpty());
        assertTrue(repo.keywordSearch("zzqxw", 5).isEmpty());
    }
}
