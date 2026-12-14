package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for {@link HudFrontFaceReadback} (#1608 / q-facet-v040-1747).
 * Executes the production gate, frame selection, capture cap, rectangle
 * aggregation and log formatter directly without a Vulkan device.
 */
final class HudFrontFaceReadbackTest {

    @Test
    void propertyGateDefaultsOffAndHonoursDirectOrProbesProperty() {
        String prevDirect = System.getProperty(HudFrontFaceReadback.PROPERTY);
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(HudFrontFaceReadback.PROPERTY);
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertFalse(HudFrontFaceReadback.isEnabled());

            System.setProperty(HudFrontFaceReadback.PROPERTY, "true");
            assertTrue(HudFrontFaceReadback.isEnabled());

            System.setProperty(HudFrontFaceReadback.PROPERTY, "false");
            assertFalse(HudFrontFaceReadback.isEnabled());

            System.clearProperty(HudFrontFaceReadback.PROPERTY);
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    "other.flag," + HudFrontFaceReadback.PROPERTY);
            assertTrue(HudFrontFaceReadback.isEnabled());
        } finally {
            restoreProperty(HudFrontFaceReadback.PROPERTY, prevDirect);
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void frameLimitAndFrameSelectionFollowTheProbesTokens() {
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertEquals(HudFrontFaceReadback.DEFAULT_LIMIT, HudFrontFaceReadback.frameLimit());
            assertEquals(-1L, HudFrontFaceReadback.targetFrame());
            assertTrue(HudFrontFaceReadback.shouldCapture(true, 5L, -1L, 0, 8));
            assertTrue(HudFrontFaceReadback.shouldCapture(true, 5L, -1L, 7, 8));
            assertFalse(HudFrontFaceReadback.shouldCapture(true, 5L, -1L, 8, 8));
            assertFalse(HudFrontFaceReadback.shouldCapture(false, 5L, -1L, 0, 8));
            // <= 0 means unlimited capture
            assertTrue(HudFrontFaceReadback.shouldCapture(true, 5L, -1L, 1000, 0));
            // A named frame captures only on that frame.
            assertTrue(HudFrontFaceReadback.shouldCapture(true, 5L, 5L, 0, 8));
            assertFalse(HudFrontFaceReadback.shouldCapture(true, 6L, 5L, 0, 8));

            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    HudFrontFaceReadback.LIMIT_PROBE + "=3," + HudFrontFaceReadback.FRAME_PROBE + "=42");
            assertEquals(3, HudFrontFaceReadback.frameLimit());
            assertEquals(42L, HudFrontFaceReadback.targetFrame());
        } finally {
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void readbackRectNeedsAllFourTokensAndAPositiveExtent() {
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertNull(HudFrontFaceReadback.readbackRect());

            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    HudFrontFaceReadback.RECT_X_PROBE + "=10," + HudFrontFaceReadback.RECT_Y_PROBE + "=20,"
                            + HudFrontFaceReadback.RECT_W_PROBE + "=30");
            assertNull(HudFrontFaceReadback.readbackRect());

            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    HudFrontFaceReadback.RECT_X_PROBE + "=10," + HudFrontFaceReadback.RECT_Y_PROBE + "=20,"
                            + HudFrontFaceReadback.RECT_W_PROBE + "=30,"
                            + HudFrontFaceReadback.RECT_H_PROBE + "=40");
            assertArrayEquals(new int[] {10, 20, 30, 40}, HudFrontFaceReadback.readbackRect());

            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    HudFrontFaceReadback.RECT_X_PROBE + "=10," + HudFrontFaceReadback.RECT_Y_PROBE + "=20,"
                            + HudFrontFaceReadback.RECT_W_PROBE + "=0,"
                            + HudFrontFaceReadback.RECT_H_PROBE + "=40");
            assertNull(HudFrontFaceReadback.readbackRect());
        } finally {
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void channelSumsAndRectangleUsePresentedCoordinates() {
        // 2x2 bottom-up array: array row 0 is the presented bottom row.
        int[] pixels = {
                0xFF000000, 0xFFFFFFFF, // presented row 1 (bottom): black, white
                0xFF102030, 0xFF405060  // presented row 0 (top)
        };
        long[] sums = HudFrontFaceReadback.channelSums(pixels);
        assertArrayEquals(new long[] {0xFF + 0x10 + 0x40, 0xFF + 0x20 + 0x50, 0xFF + 0x30 + 0x60,
                4L * 0xFF, 3L}, sums);

        // The presented top-left texel is 0xFF102030: presented (0,0) maps to array row 1.
        long[] topLeft = HudFrontFaceReadback.channelSumsRect(pixels, 2, 2, new int[] {0, 0, 1, 1});
        assertArrayEquals(new long[] {0x10, 0x20, 0x30, 0xFF, 1L}, topLeft);
        // The presented bottom-left texel is black: presented (0,1) maps to array row 0.
        long[] bottomLeft = HudFrontFaceReadback.channelSumsRect(pixels, 2, 2, new int[] {0, 1, 1, 1});
        assertArrayEquals(new long[] {0L, 0L, 0L, 0xFF, 1L}, bottomLeft);
        // A rectangle outside the target clamps to nothing and sums to zero.
        assertArrayEquals(new long[] {0L, 0L, 0L, 0L, 0L},
                HudFrontFaceReadback.channelSumsRect(pixels, 2, 2, new int[] {5, 5, 2, 2}));
        assertNull(HudFrontFaceReadback.clampRect(new int[] {5, 5, 2, 2}, 2, 2));
        assertArrayEquals(new int[] {1, 1, 1, 1},
                HudFrontFaceReadback.clampRect(new int[] {1, 1, 5, 5}, 2, 2));
    }

    @Test
    void formatLineCarriesMeansAndTheClampedRectangle() {
        int[] pixels = {0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF000000};
        String plain = HudFrontFaceReadback.formatLine("front", 7L, 0, 2, 2, pixels, null);
        assertEquals("[Facet] FACET_HUD_FRONT_FACE_READBACK stage=front frame=7 face=0 2x2"
                + " mean=191,191,191,255 nonWhite=1/4 srcA=4/4 srcAPartial=0 srcAFull=4", plain);
        String withRect = HudFrontFaceReadback.formatLine("post", 7L, 1, 2, 2, pixels,
                new int[] {0, 0, 1, 1});
        assertTrue(withRect.contains(" rect=0,0,1,1 rectMean=255,255,255,255 rectNonWhite=0/1"
                + " rectSrcA=1/1 rectSrcAPartial=0 rectSrcAFull=1"), withRect);
    }

    @Test
    void preStageNamesTheDestinationReadBeforeTheCompositeRecord() {
        // stage=pre (q-facet-v040-1779) is a distinct stage from front/back/post, and the
        // formatter carries it verbatim so a leg log can pair pre and post lines per frame.
        assertEquals("pre", HudFrontFaceReadback.STAGE_PRE);
        assertFalse(HudFrontFaceReadback.STAGE_PRE.equals(HudFrontFaceReadback.STAGE_FRONT));
        assertFalse(HudFrontFaceReadback.STAGE_PRE.equals(HudFrontFaceReadback.STAGE_POST));
        int[] pixels = {0xFFFFFFFF, 0xFF000000, 0xFF000000, 0xFF000000};
        String pre = HudFrontFaceReadback.formatLine(HudFrontFaceReadback.STAGE_PRE, 9L, 0, 2, 2,
                pixels, new int[] {0, 0, 1, 1});
        assertTrue(pre.contains("stage=pre frame=9"), pre);
        assertTrue(pre.contains("rectMean=0,0,0,255"), pre);
    }

    @Test
    void alphaCoverageSplitsTheCompositeEffectiveSet() {
        // The premultiplied-over destination term is dst * (1 - srcA): srcA = 0 is the identity,
        // 0 < srcA < 255 scales the destination, srcA = 255 replaces it.
        int[] pixels = {
                0xFF000000, // full
                0x00102030, // zero: colour bytes are invisible to the composite
                0x80102030, // partial
                0xFF405060, // full
        };
        assertArrayEquals(new long[] {3L, 1L, 2L}, HudFrontFaceReadback.alphaCoverage(pixels));
        assertArrayEquals(new long[] {0L, 0L, 0L}, HudFrontFaceReadback.alphaCoverage(null));
        // Presented top-left of the 2x2 is array index 2 (the partial texel).
        assertArrayEquals(new long[] {1L, 1L, 0L},
                HudFrontFaceReadback.alphaCoverageRect(pixels, 2, 2, new int[] {0, 0, 1, 1}));
        assertArrayEquals(new long[] {0L, 0L, 0L},
                HudFrontFaceReadback.alphaCoverageRect(pixels, 2, 2, new int[] {5, 5, 2, 2}));
    }

    private static void restoreProperty(String key, String prev) {
        if (prev == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, prev);
        }
    }
}
