package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.DynamicLightService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1752 audit leg: {@link DynamicLightAccumulator#offer} caches the farthest
 * survivor's slot so a candidate offered to a full accumulator settles in O(1)
 * instead of rescanning all {@link DynamicLightService#MAX_LIGHTS} slots. These
 * pins hold the cached selection to the exact rule the rescan implemented: the
 * nearest sources win, a candidate no nearer than the farthest survivor is
 * refused, and on a distance tie the first farthest slot is the one replaced.
 */
class DynamicLightAccumulatorFarthestCacheTest {

    private static final double RADIUS = DynamicLightService.MAX_GATHER_RADIUS;

    private static float[] worldSources(DynamicLightAccumulator accumulator) {
        float[] out = new float[DynamicLightService.MAX_LIGHTS * 4];
        int written = accumulator.copyWorldSources(out);
        float[] trimmed = new float[written * 4];
        System.arraycopy(out, 0, trimmed, 0, trimmed.length);
        return trimmed;
    }

    private static boolean hasSource(float[] sources, float x, float level) {
        for (int i = 0; i < sources.length; i += 4) {
            if (sources[i] == x && sources[i + 3] == level) {
                return true;
            }
        }
        return false;
    }

    private static float maxX(float[] sources) {
        float max = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < sources.length; i += 4) {
            max = Math.max(max, sources[i]);
        }
        return max;
    }

    @Test
    void fullAccumulatorRefusesNoNearerAndReplacesFarthestRepeatedly() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0, RADIUS);
        // Fill farthest-first so the cached slot starts at slot 0 (x = 64).
        for (int x = DynamicLightService.MAX_LIGHTS; x >= 1; x--) {
            accumulator.offer(x, 0.0, 0.0, 15.0f);
        }
        assertEquals(DynamicLightService.MAX_LIGHTS, accumulator.count());

        accumulator.offer(65.0, 0.0, 0.0, 15.0f);
        assertEquals(64.0f, maxX(worldSources(accumulator)), "a farther candidate is refused");
        accumulator.offer(64.0, 0.0, 0.0, 14.0f);
        assertFalse(hasSource(worldSources(accumulator), 64.0f, 14.0f),
                "a candidate no nearer than the farthest survivor is refused");

        accumulator.offer(63.5, 0.0, 0.0, 13.0f);
        float[] afterFirst = worldSources(accumulator);
        assertTrue(hasSource(afterFirst, 63.5f, 13.0f), "a nearer candidate replaces the farthest");
        assertFalse(hasSource(afterFirst, 64.0f, 15.0f), "the old farthest is gone");

        // The cache must now name 63.5 (not the stale slot contents): 63.6 is refused,
        // 63.4 replaces it, and then 63.0 is the farthest survivor.
        accumulator.offer(63.6, 0.0, 0.0, 12.0f);
        assertFalse(hasSource(worldSources(accumulator), 63.6f, 12.0f));
        accumulator.offer(63.4, 0.0, 0.0, 11.0f);
        float[] afterSecond = worldSources(accumulator);
        assertTrue(hasSource(afterSecond, 63.4f, 11.0f));
        assertFalse(hasSource(afterSecond, 63.5f, 13.0f));
        accumulator.offer(63.45, 0.0, 0.0, 10.0f);
        assertFalse(hasSource(worldSources(accumulator), 63.45f, 10.0f),
                "63.4 is now the farthest survivor, so 63.45 is refused");
    }

    @Test
    void distanceTieReplacesTheFirstFarthestSlot() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0, RADIUS);
        for (int x = 1; x <= DynamicLightService.MAX_LIGHTS - 2; x++) {
            accumulator.offer(x, 0.0, 0.0, 15.0f);
        }
        accumulator.offer(100.0, 0.0, 0.0, 15.0f);
        accumulator.offer(100.0, 0.0, 0.0, 14.0f);
        assertEquals(DynamicLightService.MAX_LIGHTS, accumulator.count());

        accumulator.offer(99.0, 0.0, 0.0, 13.0f);
        float[] afterFirst = worldSources(accumulator);
        assertFalse(hasSource(afterFirst, 100.0f, 15.0f),
                "the first of the tied farthest slots is replaced first");
        assertTrue(hasSource(afterFirst, 100.0f, 14.0f));
        assertTrue(hasSource(afterFirst, 99.0f, 13.0f));

        accumulator.offer(98.0, 0.0, 0.0, 12.0f);
        float[] afterSecond = worldSources(accumulator);
        assertFalse(hasSource(afterSecond, 100.0f, 14.0f),
                "the remaining tied slot is the next farthest");
        assertTrue(hasSource(afterSecond, 98.0f, 12.0f));
    }

    @Test
    void beginResetsTheCachedFarthest() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0, RADIUS);
        for (int x = 1; x <= DynamicLightService.MAX_LIGHTS; x++) {
            accumulator.offer(x, 0.0, 0.0, 15.0f);
        }
        accumulator.begin(0.0, 0.0, 0.0, RADIUS);
        accumulator.offer(5.0, 0.0, 0.0, 15.0f);
        assertEquals(1, accumulator.count());
        float[] sources = worldSources(accumulator);
        assertEquals(4, sources.length);
        assertTrue(hasSource(sources, 5.0f, 15.0f));
    }
}
