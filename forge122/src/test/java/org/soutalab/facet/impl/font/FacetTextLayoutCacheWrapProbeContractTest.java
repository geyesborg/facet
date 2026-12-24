package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wrap lookup's reusable-probe contract (#1822): {@code wrap} is asked every frame, so its lookup
 * re-sets one probe key instead of allocating a fresh key per call, hit included. The probe is never
 * stored - an insertion files its own key - so re-setting it for the next question cannot move an
 * installed entry, and the access-order eviction answers exactly as it did with a fresh key per lookup.
 */
class FacetTextLayoutCacheWrapProbeContractTest {

    private static FacetTextLayoutCache cache(int wrapCapacity) {
        return new FacetTextLayoutCache(Thread.currentThread(), 4, wrapCapacity);
    }

    @Test
    void aProbeLookupAnswersHitsAndMissesByTextAndWidth() {
        FacetTextLayoutCache cache = cache(4);

        assertNull(cache.wrap("hello world", 10), "an unmeasured wrap is a miss");
        cache.storeWrap("hello world", 10, List.of("hello", "world"));

        assertEquals(List.of("hello", "world"), cache.wrap("hello world", 10));
        assertNull(cache.wrap("hello world", 11), "the wrap width is part of the key");
        assertNull(cache.wrap("hello worle", 10), "the text is part of the key");
        assertEquals(List.of("hello", "world"), cache.wrap(new String("hello world"), 10),
                "an equal string hits, not only the identical one");
        assertEquals(2L, cache.counters().get("wrapHits"));
        assertEquals(3L, cache.counters().get("wrapMisses"));
    }

    @Test
    void resettingTheProbeDoesNotMoveAStoredEntry() {
        FacetTextLayoutCache cache = cache(4);
        cache.storeWrap("alpha", 10, List.of("alpha"));
        cache.storeWrap("beta", 20, List.of("beta"));

        // Interleave lookups so the probe is re-set to other inputs between hits on each entry.
        assertEquals(List.of("alpha"), cache.wrap("alpha", 10));
        assertNull(cache.wrap("gamma", 30));
        assertEquals(List.of("beta"), cache.wrap("beta", 20));
        assertNull(cache.wrap("alpha", 20), "alpha was stored at width 10, not 20");
        assertEquals(List.of("alpha"), cache.wrap("alpha", 10),
                "the stored key still answers after the probe was re-set away and back");
        assertEquals(2, cache.wrapEntries());
    }

    @Test
    void accessOrderEvictionIsUnchangedThroughTheProbe() {
        FacetTextLayoutCache cache = cache(2);
        cache.storeWrap("a", 10, List.of("a"));
        cache.storeWrap("b", 10, List.of("b"));

        // Touch "a" through the probe so "b" becomes the eldest, then overflow.
        assertNotNull(cache.wrap("a", 10));
        cache.storeWrap("c", 10, List.of("c"));

        assertEquals(2, cache.wrapEntries(), "capacity holds");
        assertNotNull(cache.wrap("a", 10), "recently used entry survives");
        assertNull(cache.wrap("b", 10), "the least recently used entry is the one evicted");
        assertNotNull(cache.wrap("c", 10));
        assertTrue(cache.counters().get("evictions") >= 1);
    }

    @Test
    void theProbeIsOneReusedKeyAndIsNeverStored() throws Exception {
        FacetTextLayoutCache cache = cache(4);
        Field probeField = null;
        Field wrapsField = null;
        for (Field field : FacetTextLayoutCache.class.getDeclaredFields()) {
            if (field.getType().getSimpleName().equals("WrapKey")) {
                probeField = field;
            }
            if (field.getName().equals("wraps")) {
                wrapsField = field;
            }
        }
        assertNotNull(probeField, "the wrap lookup keeps one reusable probe key");
        assertNotNull(wrapsField);
        probeField.setAccessible(true);
        wrapsField.setAccessible(true);
        Object probe = probeField.get(cache);
        assertNotNull(probe);

        cache.storeWrap("alpha", 10, List.of("alpha"));
        assertEquals(List.of("alpha"), cache.wrap("alpha", 10));
        assertNull(cache.wrap("beta", 10));

        assertSame(probe, probeField.get(cache), "the same probe instance serves every lookup");
        Map<?, ?> wraps = (Map<?, ?>) wrapsField.get(cache);
        assertEquals(1, wraps.size());
        for (Object storedKey : wraps.keySet()) {
            assertNotSame(probe, storedKey, "an insertion stores its own key, never the probe");
        }
    }
}
