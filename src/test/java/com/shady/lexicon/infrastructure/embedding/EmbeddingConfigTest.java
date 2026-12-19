package com.shady.lexicon.infrastructure.embedding;

import com.shady.lexicon.application.EmbeddingPort;
import com.shady.lexicon.application.RetrievalSettings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddingConfigTest {

    private EmbeddingPort select(boolean enabled, String mode, String key, boolean allowNoKey) {
        // Mirrors the shipped defaults: SiliconFlow BAAI/bge-m3, no
        // `dimensions` parameter, 60s timeout (free-tier cold start).
        return EmbeddingConfig.select(enabled, mode,
                "https://api.siliconflow.cn/v1", key, "BAAI/bge-m3",
                1024, false, allowNoKey, 60, 2);
    }

    @Test
    void disabledByDefaultDegradesToLexical() {
        EmbeddingPort port = select(false, "openai", "sk-test", false);
        assertInstanceOf(DisabledEmbeddingClient.class, port);
        assertFalse(port.isAvailable());
        assertTrue(port.embedQuery("run").isEmpty());
    }

    @Test
    void autoWithoutKeyNeverSilentlyUsesHash() {
        EmbeddingPort port = select(true, "auto", "", false);
        assertInstanceOf(DisabledEmbeddingClient.class, port);
    }

    @Test
    void autoWithKeyUsesProvider() {
        EmbeddingPort port = select(true, "auto", "sk-test", false);
        assertInstanceOf(OpenAiCompatibleEmbeddingAdapter.class, port);
        assertTrue(port.isAvailable());
        assertTrue(port.isSemantic());
        assertEquals("BAAI/bge-m3", port.modelName());
        assertEquals(1024, port.dimension());
    }

    @Test
    void openaiWithoutKeyDegradesUnlessLocalAllowed() {
        assertInstanceOf(DisabledEmbeddingClient.class,
                select(true, "openai", "", false));
        // Local model server (Ollama + bge-m3): keyless is explicit opt-in.
        assertInstanceOf(OpenAiCompatibleEmbeddingAdapter.class,
                select(true, "openai", "", true));
    }

    @Test
    void hashModeIsExplicitDemo() {
        EmbeddingPort port = select(true, "hash", "", false);
        assertInstanceOf(HashEmbeddingClient.class, port);
        assertFalse(port.isSemantic());
    }

    @Test
    void unknownModeDegrades() {
        assertInstanceOf(DisabledEmbeddingClient.class,
                select(true, "banana", "sk-test", false));
    }

    @Test
    void retrievalSettingsScoreFloorDefaultsPerModelKind() {
        EmbeddingConfig config = new EmbeddingConfig();
        RetrievalSettings provider = config.retrievalSettings(
                select(true, "auto", "sk-test", false), true, 5, 1.0, 1.0, 60, -1);
        assertTrue(provider.vectorEnabled());
        assertEquals(0.45, provider.minVectorScore());
        RetrievalSettings hash = config.retrievalSettings(
                select(true, "hash", "", false), true, 5, 1.0, 1.0, 60, -1);
        assertEquals(0.50, hash.minVectorScore());
        RetrievalSettings off = config.retrievalSettings(
                select(false, "auto", "sk-test", false), false, 5, 1.0, 1.0, 60, -1);
        assertFalse(off.vectorEnabled());
        RetrievalSettings explicit = config.retrievalSettings(
                select(true, "hash", "", false), true, 5, 1.0, 1.0, 60, 0.3);
        assertEquals(0.3, explicit.minVectorScore());
    }
}
