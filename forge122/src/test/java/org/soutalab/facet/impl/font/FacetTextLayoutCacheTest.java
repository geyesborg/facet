package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The text layout memo's contract (issue #429 section 11). The class is the whole decision surface: the mixin
 * only stores what the vanilla body returned and replays it, so a bug here is a wrong width on screen, and the
 * pins below are the width/wrap answers' shape.
 */
class FacetTextLayoutCacheTest {

    private static FacetTextLayoutCache cache() {
        return new FacetTextLayoutCache(Thread.currentThread(), 4, 2);
    }

    @Test
    void aStoredWidthIsServedAndAMissIsNot() {
        FacetTextLayoutCache cache = cache();

        assertNull(cache.width("Facet"), "an unmeasured string is a miss");
        cache.storeWidth("Facet", 41);

        assertEquals(41, cache.width("Facet").intValue());
        assertEquals(1L, cache.counters().get("widthHits"));
        assertEquals(1L, cache.counters().get("widthMisses"));
        assertNull(cache.width("Other"), "no width is invented for an unmeasured string");
    }

    @Test
    void widthsAreBoundedByCapacityAndEvictLeastRecentlyUsedFirst() {
        FacetTextLayoutCache cache = cache();
        cache.storeWidth("a", 1);
        cache.storeWidth("b", 2);
        cache.storeWidth("c", 3);
        cache.storeWidth("d", 4);
        assertEquals(4, cache.widthEntries());

        // Touch "a" so "b" becomes the eldest, then overflow.
        assertEquals(1, cache.width("a").intValue());
        cache.storeWidth("e", 5);

        assertEquals(4, cache.widthEntries(), "capacity holds");
        assertNotNull(cache.width("a"), "recently used entry survives");
        assertNull(cache.width("b"), "the least recently used entry is the one evicted");
        assertTrue(cache.counters().get("evictions") >= 1);
    }

    @Test
    void wrapAnswersAreStoredAndHandedOutAsCopies() {
        FacetTextLayoutCache cache = cache();
        assertNull(cache.wrap("hello world", 10));

        cache.storeWrap("hello world", 10, List.of("hello", "world"));
        List<String> hit = cache.wrap("hello world", 10);

        assertNotNull(hit);
        assertEquals(List.of("hello", "world"), hit);
        hit.add("mutation");
        assertEquals(List.of("hello", "world"), cache.wrap("hello world", 10),
                "a caller mutating its list must not corrupt the cached layout");
        assertNull(cache.wrap("hello world", 11), "the wrap width is part of the key");
    }

    @Test
    void invalidationDropsEveryEntryAndBumpsTheGeneration() {
        FacetTextLayoutCache cache = cache();
        cache.storeWidth("x", 9);
        cache.storeWrap("x", 9, List.of("x"));
        int before = cache.generation();
        assertEquals(2, cache.size());

        cache.invalidate("resource-reload");

        assertEquals(before + 1, cache.generation());
        assertEquals(0, cache.size());
        assertEquals("resource-reload", cache.lastInvalidation());
        assertNull(cache.width("x"), "a reload's widths are not the previous tables' widths");
    }

    @Test
    void aForeignThreadBypassesTheCacheEntirely() throws InterruptedException {
        FacetTextLayoutCache cache = new FacetTextLayoutCache(Thread.currentThread(), 4, 2);
        // The owner is this thread; a worker thread must neither read nor write.
        cache.storeWidth("shared", 7);

        final Object[] seen = new Object[2];
        Thread worker = new Thread(() -> {
            seen[0] = cache.width("shared");
            cache.storeWidth("shared", 999);
            seen[1] = cache.width("other");
        });
        worker.start();
        worker.join();

        assertNull(seen[0], "an off-owner-thread lookup is a miss, not a race on a LinkedHashMap");
        assertNull(seen[1], "an off-owner-thread store is dropped");
        assertEquals(7, cache.width("shared").intValue(), "the owner's value is unchanged");
        assertTrue(cache.counters().get("bypassed") >= 2);
    }

    @Test
    void veryLongStringsAreMeasuredButNeverStored() {
        FacetTextLayoutCache cache = cache();
        String longText = "x".repeat(FacetTextLayoutCache.MAX_KEY_LENGTH + 1);

        cache.storeWidth(longText, 123);

        assertNull(cache.width(longText));
        assertEquals(0, cache.widthEntries());
        assertEquals(0L, cache.counters().get("widthStores"));
    }

    @Test
    void nullTextIsAMissWithoutTouchingTheCache() {
        FacetTextLayoutCache cache = cache();

        assertNull(cache.width(null));
        cache.storeWidth(null, 5);
        assertEquals(0, cache.size());
        assertNull(cache.wrap(null, 10));
    }

    @Test
    void theSummaryReportsSizesAndHitRates() {
        FacetTextLayoutCache cache = cache();
        cache.storeWidth("s", 3);
        cache.width("s");
        cache.width("miss");

        Map<String, Long> counters = cache.counters();
        assertEquals(1L, counters.get("widthHits"));
        assertEquals(1L, counters.get("widthMisses"));
        assertEquals(1L, counters.get("widthStores"));
        String summary = cache.summary();
        assertTrue(summary.contains("width=1/4"), summary);
        assertTrue(summary.contains("widthHit=50%"), summary);
    }

    @Test
    void capacityIsAtLeastOneEvenWhenAskedForLess() {
        FacetTextLayoutCache cache = new FacetTextLayoutCache(Thread.currentThread(), 0, 0);
        cache.storeWidth("a", 1);
        cache.storeWidth("b", 2);
        assertEquals(1, cache.widthEntries());
        assertThrows(UnsupportedOperationException.class, () -> cache.counters().put("x", 1L));
    }
}
