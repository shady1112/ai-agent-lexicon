package com.shady.lexicon;

import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.application.EmbeddingPort;
import com.shady.lexicon.application.IntentRouter;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.application.LlmPort;
import com.shady.lexicon.application.RankFusion;
import com.shady.lexicon.application.RetrievalSettings;
import com.shady.lexicon.domain.DictionaryEntry;
import com.shady.lexicon.infrastructure.embedding.HashEmbeddingClient;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import com.shady.lexicon.infrastructure.persistence.InMemorySeedDictionaryRepository;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 2: RRF fusion, score floor, degradation, switch behaviour.
 * Fake embedding/repository -- no network, no database.
 */
class HybridRetrievalTest {

    private static DictionaryEntry entry(String headword, String source) {
        return new DictionaryEntry(headword, headword, null, null, source,
                List.of(new DictionaryEntry.Sense("noun", "def of " + headword,
                        "释义", null, List.of(), List.of(), List.of())));
    }

    private static final class FakeRepository implements DictionaryRepository {
        List<DictionaryEntry> keyword = List.of();
        List<ScoredEntry> vector = List.of();
        final AtomicInteger vectorCalls = new AtomicInteger();

        @Override
        public Optional<DictionaryEntry> findByHeadword(String headword) {
            return Optional.empty();
        }

        @Override
        public Optional<String> resolveLemma(String form) {
            return Optional.empty();
        }

        @Override
        public List<DictionaryEntry> keywordSearch(String query, int limit) {
            return keyword.stream().limit(limit).toList();
        }

        @Override
        public List<ScoredEntry> vectorSearch(float[] q, String model, int limit) {
            vectorCalls.incrementAndGet();
            return vector.stream().limit(limit).toList();
        }
    }

    private static final class FakeEmbedding implements EmbeddingPort {
        boolean fail;

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public String modelName() {
            return "fake-embedding";
        }

        @Override
        public int dimension() {
            return 4;
        }

        @Override
        public boolean isSemantic() {
            return true;
        }

        @Override
        public Optional<float[]> embedQuery(String text) {
            if (fail) throw new IllegalStateException("provider down");
            return Optional.of(new float[]{1, 0, 0, 0});
        }

        @Override
        public List<float[]> embedAll(List<String> texts) {
            return texts.stream().map(t -> new float[]{1, 0, 0, 0}).toList();
        }
    }

    private LexiconAgentService service(FakeRepository repo, FakeEmbedding embedding,
                                        RetrievalSettings settings, LlmPort llm) {
        return new LexiconAgentService(new IntentRouter(), new EnglishTokenizer(),
                repo, llm, embedding, settings);
    }

    private static RetrievalSettings enabled(double minScore) {
        return new RetrievalSettings(true, 5, 1.0, 1.0, 60, minScore);
    }

    @Test
    void rrfAgreementBeatsSingleChannelTopHit() {
        DictionaryEntry a = entry("alpha", "ecdict");
        DictionaryEntry b = entry("beta", "ecdict");
        DictionaryEntry c = entry("gamma", "ecdict");
        // lexical: a > b ; vector: c > b  -> b (in both) wins under RRF.
        List<DictionaryEntry> fused = RankFusion.fuse(List.of(
                new RankFusion.WeightedList(List.of(a, b), 1.0),
                new RankFusion.WeightedList(List.of(c, b), 1.0)), 60, 5);
        assertEquals(List.of("beta", "alpha", "gamma"),
                fused.stream().map(DictionaryEntry::headword).toList());
    }

    @Test
    void rrfWeightsAndSourceDedupe() {
        DictionaryEntry seedRun = entry("run", "seed-demo");
        DictionaryEntry ecdictRun = entry("run", "ecdict");
        List<DictionaryEntry> fused = RankFusion.fuse(List.of(
                new RankFusion.WeightedList(List.of(seedRun), 1.0),
                new RankFusion.WeightedList(List.of(ecdictRun, seedRun), 1.0)), 60, 5);
        // Same headword from two sources stays two citable entries; the
        // duplicated seed entry merges into one.
        assertEquals(2, fused.size());
        assertEquals("seed-demo", fused.get(0).sourceCode());
    }

    @Test
    void vectorOnlyHitAboveFloorRescuesDescriptiveQuery() {
        FakeRepository repo = new FakeRepository();
        repo.vector = List.of(new DictionaryRepository.ScoredEntry(
                entry("serendipity", "ecdict"), 0.82));
        LexiconAgentService.AgentReply reply = service(repo, new FakeEmbedding(),
                enabled(0.45), new MockLlmClient())
                .chat("意外发现美好事物的运气叫什么");
        assertEquals(1, reply.evidence().size());
        assertEquals("serendipity", reply.evidence().get(0).headword());
        assertEquals("ecdict", reply.evidence().get(0).sourceCode(),
                "evidence keeps its source citation");
    }

    @Test
    void vectorHitBelowFloorIsNotEvidenceAndSkipsLlm() {
        FakeRepository repo = new FakeRepository();
        repo.vector = List.of(new DictionaryRepository.ScoredEntry(
                entry("accident", "ecdict"), 0.33));
        AtomicInteger llmCalls = new AtomicInteger();
        LlmPort counting = new LlmPort() {
            @Override
            public ChatResult chat(List<Message> messages) {
                llmCalls.incrementAndGet();
                return new ChatResult("invented", "fake", 0, 0);
            }

            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        LexiconAgentService.AgentReply reply = service(repo, new FakeEmbedding(),
                enabled(0.45), counting).chat("zzqxw 是什么意思");
        assertTrue(reply.evidence().isEmpty());
        assertTrue(reply.answer().contains("未收录"));
        assertEquals(0, llmCalls.get(), "below-floor neighbours must not reach the LLM");
    }

    @Test
    void embeddingFailureDegradesToLexical() {
        FakeRepository repo = new FakeRepository();
        repo.keyword = List.of(entry("resilient", "seed-demo"));
        FakeEmbedding embedding = new FakeEmbedding();
        embedding.fail = true;
        List<DictionaryEntry> hits = service(repo, embedding, enabled(0.45),
                new MockLlmClient()).hybridSearch("recover quickly difficulties", 5);
        assertEquals(List.of("resilient"),
                hits.stream().map(DictionaryEntry::headword).toList());
    }

    @Test
    void switchOffIsStageOneLexicalOnly() {
        FakeRepository repo = new FakeRepository();
        repo.keyword = List.of(entry("resilient", "seed-demo"));
        repo.vector = List.of(new DictionaryRepository.ScoredEntry(
                entry("serendipity", "ecdict"), 0.99));
        List<DictionaryEntry> hits = service(repo, new FakeEmbedding(),
                RetrievalSettings.lexicalOnly(), new MockLlmClient())
                .hybridSearch("recover quickly", 5);
        assertEquals(List.of("resilient"),
                hits.stream().map(DictionaryEntry::headword).toList());
        assertEquals(0, repo.vectorCalls.get(), "vector channel must not run when off");
    }

    @Test
    void hashDemoSeedVectorSearchFindsByGlossOverlap() {
        HashEmbeddingClient hash = new HashEmbeddingClient(1024);
        InMemorySeedDictionaryRepository repo = new InMemorySeedDictionaryRepository(hash);
        List<DictionaryRepository.ScoredEntry> hits = repo.vectorSearch(
                hash.embed("意外发现美好事物"), HashEmbeddingClient.MODEL_NAME, 5);
        assertEquals("serendipity", hits.get(0).entry().headword());
        assertTrue(hits.get(0).score() > 0.5);
        // Wrong model / dimension -> empty, not an error.
        assertTrue(repo.vectorSearch(hash.embed("run"), "embedding-3", 5).isEmpty());
        assertTrue(repo.vectorSearch(new float[8], HashEmbeddingClient.MODEL_NAME, 5).isEmpty());
    }
}
