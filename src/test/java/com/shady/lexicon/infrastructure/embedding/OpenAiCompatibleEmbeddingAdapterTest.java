package com.shady.lexicon.infrastructure.embedding;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleEmbeddingAdapterTest {

    private OpenAiCompatibleEmbeddingAdapter adapter(boolean sendDimensions) {
        return new OpenAiCompatibleEmbeddingAdapter(
                "https://open.bigmodel.cn/api/paas/v4/", "sk-test", "embedding-3",
                2, sendDimensions, 30, 2);
    }

    @Test
    void requestBodyCarriesModelInputDimensions() {
        Map<String, Object> body = adapter(true).requestBody(List.of("run", "bank"));
        assertEquals("embedding-3", body.get("model"));
        assertEquals(List.of("run", "bank"), body.get("input"));
        assertEquals(2, body.get("dimensions"));
        assertFalse(adapter(false).requestBody(List.of("run")).containsKey("dimensions"),
                "local servers may reject the dimensions parameter");
    }

    @Test
    void parseOrdersByIndexAndValidatesDimension() {
        String raw = """
                {"data":[{"index":1,"embedding":[0.0,1.0]},
                         {"index":0,"embedding":[1.0,0.0]}],
                 "usage":{"total_tokens":7}}""";
        List<float[]> vectors = adapter(true).parse(raw, 2, 2);
        assertEquals(1.0f, vectors.get(0)[0]);
        assertEquals(1.0f, vectors.get(1)[1]);
        assertThrows(IllegalStateException.class, () -> adapter(true).parse(raw, 3, 2));
        IllegalStateException dim = assertThrows(IllegalStateException.class,
                () -> adapter(true).parse(raw, 2, 1024));
        assertTrue(dim.getMessage().contains("EMBEDDING_DIMENSION"));
    }

    @Test
    void retryableStatusesAndBackoff() {
        assertTrue(OpenAiCompatibleEmbeddingAdapter.isRetryableStatus(429));
        assertTrue(OpenAiCompatibleEmbeddingAdapter.isRetryableStatus(503));
        assertFalse(OpenAiCompatibleEmbeddingAdapter.isRetryableStatus(401));
        assertEquals(2000, OpenAiCompatibleEmbeddingAdapter.backoffMillis(0, "2"));
        assertEquals(500, OpenAiCompatibleEmbeddingAdapter.backoffMillis(0, null));
        assertEquals(1000, OpenAiCompatibleEmbeddingAdapter.backoffMillis(1, "junk"));
    }

    @Test
    void zhipuEmptyBalance429IsNotRetried() {
        // Live-verified 2026-12-18: paid embedding on a zero-balance
        // account returns 429 code 1113, unlike rate-limit code 1305.
        String balance = "{\"error\":{\"code\":\"1113\",\"message\":\"insufficient balance\"}}";
        String rateLimit = "{\"error\":{\"code\":\"1305\",\"message\":\"too many requests\"}}";
        assertFalse(OpenAiCompatibleEmbeddingAdapter.isRetryable(429, balance));
        assertTrue(OpenAiCompatibleEmbeddingAdapter.isRetryable(429, rateLimit));
        assertTrue(OpenAiCompatibleEmbeddingAdapter.isRetryable(503, balance));
        assertFalse(OpenAiCompatibleEmbeddingAdapter.isRetryable(401, rateLimit));
    }
}
