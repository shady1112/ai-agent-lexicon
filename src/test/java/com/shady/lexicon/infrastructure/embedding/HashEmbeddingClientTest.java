package com.shady.lexicon.infrastructure.embedding;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HashEmbeddingClientTest {

    private final HashEmbeddingClient client = new HashEmbeddingClient(1024);

    @Test
    void deterministicUnitNorm1024() {
        float[] v1 = client.embed("serendipity luck chance");
        float[] v2 = client.embed("serendipity luck chance");
        assertEquals(1024, v1.length);
        double norm = 0;
        for (int i = 0; i < v1.length; i++) {
            assertEquals(v1[i], v2[i]);
            norm += (double) v1[i] * v1[i];
        }
        assertEquals(1.0, norm, 1e-5);
        assertFalse(client.isSemantic(), "hash vectors must never claim semantics");
        assertEquals("hash-demo-v1", client.modelName());
    }

    @Test
    void crossLanguageFixtureMatchesPython() {
        // Same fixture as scripts/etl/test_etl.py EmbedSensesTest: stored
        // (Python) and query (Java) hash vectors must align bucket-for-bucket.
        float[] v = client.embed("serendipity luck chance");
        assertEquals(0.57735, v[705], 1e-5);
        assertEquals(-0.57735, v[880], 1e-5);
        assertEquals(0.57735, v[909], 1e-5);
        int nonzero = 0;
        for (float x : v) {
            if (x != 0) nonzero++;
        }
        assertEquals(3, nonzero);
    }

    @Test
    void overlapScoresHighSynonymsScoreZero() {
        float[] sense = client.embed(
                "serendipity (noun) finding something valuable by chance");
        assertTrue(cosine(client.embed("finding valuable chance"), sense) > 0.3);
        // No shared tokens -> ~0. This is token overlap, not semantics.
        assertEquals(0.0, cosine(client.embed("unexpected fortunate discovery"), sense), 1e-6);
        assertTrue(cosine(client.embed("意外发现"), client.embed("意外发现美好事物")) > 0.3);
    }

    @Test
    void emptyTextIsZeroVector() {
        float[] v = client.embed("");
        for (float x : v) {
            assertEquals(0f, x);
        }
    }

    @Test
    void senseTextCanonical() {
        assertEquals("run (verb) to move fast 跑 She runs.",
                HashEmbeddingClient.senseText("run", "verb", "to move fast", "跑", "She runs."));
        assertEquals("apple (noun) 苹果",
                HashEmbeddingClient.senseText("apple", "noun", null, "苹果", null));
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
        }
        return dot; // both unit-norm
    }
}
