package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins the Lux feed's packing shape (q-facet-v041-0062): records are
 * 8 floats (x, y, z, radius, r, g, b, intensity), the publish carries the
 * nearest sources first, and the cap keeps the nearest - the same selection
 * Lux's own gather documents (nearest-first, farther culled). The reflective
 * read of Lux's public list is exercised by the acceptance leg; what can be
 * pinned without Lux on the classpath is this mapping, so it is.
 */
class LuxColoredLightFeedTest {

    private static float[] record(float x, float y, float z, float radius,
                                  float r, float g, float b) {
        return new float[]{x, y, z, radius, r, g, b, 1.0f};
    }

    @Test
    void packNearestOrdersByDistanceAndCopiesRecordsVerbatim() {
        LuxColoredLightFeed.seedRecordsForTest(new float[][]{
                record(30f, 64f, 0f, 12f, 1f, 0f, 0f),
                record(3f, 64f, 0f, 9f, 0f, 0f, 1f),
                record(10f, 64f, 0f, 15f, 0f, 1f, 0f),
        });
        float[] out = new float[3 * LuxColoredLightFeed.FLOATS_PER_LIGHT];
        int packed = LuxColoredLightFeed.packNearest(3, 0.0, 64.0, 0.0, 256, out);
        assertEquals(3, packed);
        // Nearest first: the blue source at distance 3 leads.
        assertEquals(3f, out[0], 0.0f);
        assertEquals(9f, out[3], 0.0f, "radius rides at offset 3");
        assertEquals(1f, out[6], 0.0f, "blue channel rides at offset 6");
        assertEquals(1f, out[7], 0.0f, "intensity is Lux's multiplier seat: 1.0");
        // Then green at 10, then red at 30.
        assertEquals(10f, out[8], 0.0f);
        assertEquals(1f, out[8 + 5], 0.0f, "green channel rides at offset 5");
        assertEquals(30f, out[16], 0.0f);
        assertEquals(1f, out[16 + 4], 0.0f, "red channel rides at offset 4");
    }

    @Test
    void packNearestCapKeepsTheNearestSources() {
        LuxColoredLightFeed.seedRecordsForTest(new float[][]{
                record(50f, 0f, 0f, 12f, 1f, 0f, 0f),
                record(5f, 0f, 0f, 12f, 0f, 1f, 0f),
                record(20f, 0f, 0f, 12f, 0f, 0f, 1f),
        });
        float[] out = new float[2 * LuxColoredLightFeed.FLOATS_PER_LIGHT];
        int packed = LuxColoredLightFeed.packNearest(3, 0.0, 0.0, 0.0, 2, out);
        assertEquals(2, packed);
        assertEquals(5f, out[0], 0.0f);
        assertEquals(20f, out[8], 0.0f, "the farthest source is the one the cap drops");
    }

    @Test
    void packNearestOfNothingIsNothing() {
        float[] out = new float[LuxColoredLightFeed.FLOATS_PER_LIGHT];
        assertEquals(0, LuxColoredLightFeed.packNearest(0, 0.0, 0.0, 0.0, 256, out));
    }
}
