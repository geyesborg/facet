package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void applyTintedRewritesRadiusToLevelAndMarksTheRedChannel() {
        // Issue #1752, group 4: in Tinted mode the radius becomes the level on
        // the 0..15 scale and red rides as the tinted marker, so the terrain
        // shader applies the torch brightness rule and recovers the colour.
        float[] record = record(3f, 64f, 0f, 20f, 0.5f, 0.25f, 1f);
        LuxColoredLightFeed.applyTinted(record);
        assertEquals(15f, record[3], 0.0f, "the radius caps to the level scale");
        assertEquals(-2.5f, record[4], 0.0f, "red encodes as -2 - red");
        assertEquals(0.25f, record[5], 0.0f, "green rides verbatim");
        assertEquals(1f, record[6], 0.0f, "blue rides verbatim");
        assertEquals(1f, record[7], 0.0f, "intensity is kept for the grid ranking");

        float[] small = record(0f, 0f, 0f, 9f, 0f, 0f, 0f);
        LuxColoredLightFeed.applyTinted(small);
        assertEquals(9f, small[3], 0.0f, "a radius inside the scale keeps its value as the level");
    }

    @Test
    void snapshotReusesTheScratchAndAllocatesNothingPerFrame() {
        // publish snapshots Lux's list once per frame; a fresh toArray()
        // allocated an Object[] every frame despite the reused publish
        // scratch around it.
        java.util.List<Object> lights = new java.util.ArrayList<>();
        for (int i = 0; i < 64; i++) {
            lights.add(new Object());
        }
        assertEquals(64, LuxColoredLightFeed.snapshotInto(lights));
        Object[] scratch = LuxColoredLightFeed.snapshotScratchForTest();
        assertSame(lights.get(0), scratch[0]);
        assertSame(lights.get(63), scratch[63]);

        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");
        long thread = Thread.currentThread().threadId();
        int frames = 100_000;
        long copied = 0;
        for (int i = 0; i < frames; i++) {
            copied += LuxColoredLightFeed.snapshotInto(lights);
        }
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int i = 0; i < frames; i++) {
            copied += LuxColoredLightFeed.snapshotInto(lights);
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;
        assertEquals(2L * frames * 64, copied);
        assertSame(scratch, LuxColoredLightFeed.snapshotScratchForTest(),
                "the same scratch array serves every frame");
        assertTrue(allocated < 64 * 1024, "the snapshot allocated " + allocated + " bytes over "
                + frames + " frames");
    }

    @Test
    void packNearestOfNothingIsNothing() {
        float[] out = new float[LuxColoredLightFeed.FLOATS_PER_LIGHT];
        assertEquals(0, LuxColoredLightFeed.packNearest(0, 0.0, 0.0, 0.0, 256, out));
    }
}
