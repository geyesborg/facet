package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Device-free tests for the #1560 bloom content census helper
 * (q-facet-v040-1978). These execute the production census math on synthetic
 * ARGB rectangles - the same texel form facet$readImageRectangle returns -
 * including the all-black signature the 1958 leg measured on the presented
 * frame (distinct colours near zero, lit fraction near zero).
 */
class BloomContentCensusTest {

    @Test
    void allBlackRectangleReadsAsTheBlackSignature() {
        int[] px = new int[256 * 256];
        java.util.Arrays.fill(px, 0xFF000000);
        BloomContentCensus.Census c = BloomContentCensus.compute(px);
        assertEquals(256 * 256, c.pixels);
        assertEquals(1, c.distinct);
        assertEquals(0, c.litPermille());
        assertEquals(0, c.maxChannel);
    }

    @Test
    void litSceneIsDistinguishedFromBlack() {
        int[] px = new int[64];
        for (int i = 0; i < px.length; i++) {
            px[i] = 0xFF000000 | ((i * 4) << 16) | ((255 - i * 3) << 8) | (i * 2);
        }
        BloomContentCensus.Census c = BloomContentCensus.compute(px);
        assertTrue(c.distinct > 8, "distinct=" + c.distinct);
        assertTrue(c.litPermille() > 0, "litPermille=" + c.litPermille());
        assertTrue(c.maxChannel >= BloomContentCensus.LIT_CHANNEL);
    }

    @Test
    void emptyReadIsAnEmptyCensusNotAnError() {
        BloomContentCensus.Census c = BloomContentCensus.compute(null);
        assertEquals(0, c.pixels);
        assertEquals(0, c.litPermille());
    }

    @Test
    void centreRectClampsToTheImage() {
        int[] big = BloomContentCensus.centreRect(1920, 1080);
        assertEquals(BloomContentCensus.RECT_EDGE, big[2]);
        assertEquals(BloomContentCensus.RECT_EDGE, big[3]);
        int[] small = BloomContentCensus.centreRect(100, 50);
        assertEquals(100, small[2]);
        assertEquals(50, small[3]);
        assertNull(BloomContentCensus.centreRect(0, 10));
    }

    @Test
    void latchIsConsumedOnceAndCarriesBothImages() {
        BloomContentCensus.resetLatchForTest();
        BloomContentCensus.latch(0xB100L, 512, 512, 0xAA11L, 1920, 1080);
        BloomContentCensus.Latch taken = BloomContentCensus.takeLatch();
        org.junit.jupiter.api.Assertions.assertNotNull(taken);
        assertEquals(0xB100L, taken.bloomImage());
        assertEquals(512, taken.bloomWidth());
        assertEquals(0xAA11L, taken.mainImage());
        assertEquals(1920, taken.mainWidth());
        assertEquals(1080, taken.mainHeight());
        assertNull(BloomContentCensus.takeLatch(), "a consumed latch must not be read twice");
        BloomContentCensus.resetLatchForTest();
    }

    @Test
    void latchBudgetCapsPairsAtHalfTheReadLimit() {
        BloomContentCensus.resetLatchForTest();
        int pairs = BloomContentCensus.DEFAULT_LIMIT / 2;
        for (int i = 0; i < pairs; i++) {
            BloomContentCensus.latch(0x1L, 64, 64, 0x2L, 64, 64);
            org.junit.jupiter.api.Assertions.assertNotNull(BloomContentCensus.takeLatch(),
                    "pair " + i + " is within budget");
        }
        BloomContentCensus.latch(0x1L, 64, 64, 0x2L, 64, 64);
        assertNull(BloomContentCensus.takeLatch(), "budget exhausted: no further pair may be reserved");
        BloomContentCensus.resetLatchForTest();
    }

    @Test
    void armingValueIsLatchedOnceNotReReadPerCall() throws Exception {
        // #1822 seat 36: isEnabled() sits on the sink latch seat (per
        // main-colour sampler resolve) and the adapter read seat (per
        // present), so the launch-time arming property must resolve once
        // into a static-final latch - the GuiDrawCensus.ENABLED shape -
        // instead of a System.getProperty lookup plus parse per call.
        // Structural pin (the seats are device-bound): the latch field
        // exists, is static final, and is exactly what isEnabled() returns,
        // which in turn matches the property grammar's reading.
        java.lang.reflect.Field latch = BloomContentCensus.class.getDeclaredField("ENABLED");
        int modifiers = latch.getModifiers();
        assertTrue(java.lang.reflect.Modifier.isStatic(modifiers), "ENABLED must be static");
        assertTrue(java.lang.reflect.Modifier.isFinal(modifiers), "ENABLED must be final");
        latch.setAccessible(true);
        assertEquals(latch.getBoolean(null), BloomContentCensus.isEnabled(),
                "isEnabled() must return the latched value");
        assertEquals(org.soutalab.facet.core.DebugProps.bool(BloomContentCensus.PROPERTY),
                BloomContentCensus.isEnabled(),
                "the latch must hold the arming property's launch-time value");
    }

    @Test
    void lineNamesSeatImageAndLitFraction() {
        BloomContentCensus.Census c = BloomContentCensus.compute(new int[] {0xFF804020});
        String line = BloomContentCensus.formatLine(7L, "bloom", 0x1234L, c);
        assertTrue(line.contains("FACET_BLOOM_CONTENT"));
        assertTrue(line.contains("seat=bloom"));
        assertTrue(line.contains("image=0x1234"));
        assertTrue(line.contains("litPermille=1000"));
    }
}
