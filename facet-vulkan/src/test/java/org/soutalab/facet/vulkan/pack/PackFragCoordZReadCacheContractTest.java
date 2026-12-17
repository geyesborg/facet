package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 fragCoordZ read cache in {@link PackFrameExecutor}:
 * the cached lookup must return exactly the values the underlying
 * {@code fragmentReadsFragCoordZ} scan computes, a cache hit must serve the
 * stored value without rescanning the fragment words (a later call under
 * the same key with different words keeps the first result), and distinct
 * keys stay independent. Executes the production helper; no device is used.
 */
class PackFragCoordZReadCacheContractTest {

    /** Valid SPIR-V header and no instructions: no FragCoord BuiltIn, so false. */
    private static int[] noFragCoordWords() {
        return new int[]{0x07230203, 0x00010000, 0, 8, 0};
    }

    /** Malformed module: the scan answers conservatively, so true. */
    private static int[] malformedWords() {
        return new int[]{0x07230203, 0x00010000, 0, 8, 0, (2 << 16) | 9999};
    }

    @Test
    void computedValuesMatchTheUnderlyingScan() {
        Map<String, Boolean> cache = new HashMap<>();
        assertFalse(PackFrameExecutor.fragCoordZRead(cache, "pass:begin", noFragCoordWords()));
        assertTrue(PackFrameExecutor.fragCoordZRead(cache, "pass:composite", malformedWords()));
        assertTrue(PackFrameExecutor.fragCoordZRead(cache, "pass:deferred", null));
        assertEquals(Boolean.FALSE, cache.get("pass:begin"));
        assertEquals(Boolean.TRUE, cache.get("pass:composite"));
        assertEquals(Boolean.TRUE, cache.get("pass:deferred"));
        assertEquals(3, cache.size());
    }

    @Test
    void cacheHitServesTheStoredValueWithoutRescanning() {
        Map<String, Boolean> cache = new HashMap<>();
        assertFalse(PackFrameExecutor.fragCoordZRead(cache, "pass:begin", noFragCoordWords()));
        // Same key, words that would scan to the opposite answer: the hit
        // must return the stored value and store nothing new.
        assertFalse(PackFrameExecutor.fragCoordZRead(cache, "pass:begin", malformedWords()));
        assertFalse(PackFrameExecutor.fragCoordZRead(cache, "pass:begin", null));
        assertEquals(1, cache.size());
    }

    @Test
    void distinctKeysStayIndependent() {
        Map<String, Boolean> cache = new HashMap<>();
        assertTrue(PackFrameExecutor.fragCoordZRead(cache, "pass:a", malformedWords()));
        assertFalse(PackFrameExecutor.fragCoordZRead(cache, "pass:b", noFragCoordWords()));
        assertTrue(PackFrameExecutor.fragCoordZRead(cache, "pass:a", noFragCoordWords()));
        assertFalse(PackFrameExecutor.fragCoordZRead(cache, "pass:b", malformedWords()));
        assertEquals(2, cache.size());
    }
}
