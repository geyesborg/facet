package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The load-time texture pruning policy's decision (issue #429 section 14). The pins are the narrowness of the
 * rule: only a blank image large enough to matter is skipped, and a single visible pixel keeps it.
 */
class TexturePrunePolicyTest {

    private static BufferedImage transparent(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }

    @Test
    void aFullyTransparentSheetIsPruned() {
        assertTrue(TexturePrunePolicy.pruneFullyTransparent(transparent(64, 64)));
    }

    @Test
    void oneVisiblePixelKeepsTheWholeSheet() {
        BufferedImage image = transparent(64, 64);
        image.setRGB(17, 41, 0x00FFFFFF); // alpha 0: still transparent
        assertTrue(TexturePrunePolicy.pruneFullyTransparent(image), "alpha, not colour, is what draws");

        image.setRGB(17, 41, 0x01000000);
        assertFalse(TexturePrunePolicy.pruneFullyTransparent(image), "one non-zero alpha pixel is content");
    }

    @Test
    void aSmallBlankSheetIsKeptBecauseItIsUsuallyADataCarrier() {
        assertFalse(TexturePrunePolicy.pruneFullyTransparent(transparent(TexturePrunePolicy.MIN_EDGE - 1, 64)));
        assertFalse(TexturePrunePolicy.pruneFullyTransparent(transparent(64, TexturePrunePolicy.MIN_EDGE - 1)));
        assertTrue(TexturePrunePolicy.pruneFullyTransparent(
                transparent(TexturePrunePolicy.MIN_EDGE, TexturePrunePolicy.MIN_EDGE)));
    }

    @Test
    void aNullImageIsNeverPruned() {
        assertFalse(TexturePrunePolicy.pruneFullyTransparent(null));
    }

    @Test
    void anOpaqueSheetIsKept() {
        BufferedImage image = transparent(32, 32);
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                image.setRGB(x, y, 0xFF00FF00);
            }
        }
        assertFalse(TexturePrunePolicy.pruneFullyTransparent(image));
    }

    @Test
    void theByteInterleavedFormScansTheSameWayAsTheIntForm() {
        // TYPE_4BYTE_ABGR goes through the raster fast path; the int form through getRGB. Both must agree.
        BufferedImage abgr = new BufferedImage(32, 32, BufferedImage.TYPE_4BYTE_ABGR);
        assertTrue(TexturePrunePolicy.pruneFullyTransparent(abgr));
        abgr.setRGB(3, 3, 0x0AFFFFFF);
        assertFalse(TexturePrunePolicy.pruneFullyTransparent(abgr));
    }

    @Test
    void theCountersDescribeTheWindowAndReset() {
        TexturePrunePolicy.resetCounters();
        TexturePrunePolicy.pruneFullyTransparent(transparent(64, 64));
        TexturePrunePolicy.pruneFullyTransparent(transparent(64, 64));

        assertTrue(TexturePrunePolicy.pruned() >= 2);
        assertTrue(TexturePrunePolicy.prunedBytes() >= 2L * 64 * 64 * 4);
        String summary = TexturePrunePolicy.summary();
        assertTrue(summary.contains("pruned="), summary);

        TexturePrunePolicy.resetCounters();
        assertTrue(TexturePrunePolicy.pruned() == 0L);
        assertTrue(TexturePrunePolicy.examined() == 0L);
    }
}
