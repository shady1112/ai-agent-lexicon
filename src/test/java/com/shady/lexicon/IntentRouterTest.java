package com.shady.lexicon;

import com.shady.lexicon.application.IntentRouter;
import com.shady.lexicon.domain.Intent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IntentRouterTest {

    private final IntentRouter router = new IntentRouter();

    @Test
    void routesKnownIntents() {
        assertEquals(Intent.EXAMPLE, router.route("用 serendipity 造句"));
        assertEquals(Intent.ETYMOLOGY, router.route("serendipity 的词源是什么"));
        assertEquals(Intent.LOOKUP, router.route("serendipity"));
    }
}
