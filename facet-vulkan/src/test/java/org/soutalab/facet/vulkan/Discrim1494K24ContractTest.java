package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K24 instruments (PREREG-K24, issue #1494
 * comment 7859515864). Executes the probe's pure decision helpers and
 * pins: (1) the per-window Lane 3 deltas name each window after the
 * content window separately, where K23a printed only their sum, with the
 * last window's tail bucket named as such; (2) the arm ring prints only
 * the entries whose ordinals fall inside the post-content span, in
 * ordinal order; (3) a held mark lands on the entry with the matching
 * ordinal, so a draw submitted before the content window and emitted at
 * the settle is separable from one counted after it.
 */
class Discrim1494K24ContractTest {

    @Test
    void postContentWindowsSplitPerWindow() {
        long presented = 0x2cfL;
        int[] seqs = {336, 337, 338, 339};
        long[] draws = {0L, 2L, 0L, 0L};
        long[] images = {presented, presented, presented, presented};
        long[] lane3Snaps = {100L, 130L, 160L, 190L};
        // Content window is index 1 (as in the K23 contract). Post-content
        // windows: 338 -> 160-130 = 30, 339 -> 230-190 = 40, and the last
        // window's bucket is also the tail (230-190 = 40).
        assertEquals("338:30,339:40,tail=40", Discrim1494PresentProbe.k24WindowsText(
                seqs, draws, images, lane3Snaps, 4, presented, 230L));
    }

    @Test
    void postContentWindowsNoneWithoutContentWindow() {
        int[] seqs = {336, 337};
        long[] draws = {0L, 0L};
        long[] images = {0x1L, 0x1L};
        long[] lane3Snaps = {5L, 9L};
        assertEquals("NONE", Discrim1494PresentProbe.k24WindowsText(
                seqs, draws, images, lane3Snaps, 2, 0x1L, 12L));
        assertEquals(-1L, Discrim1494PresentProbe.k24PostContentOrdinalFloor(
                draws, images, lane3Snaps, 2, 0x1L));
    }

    @Test
    void ordinalFloorIsFirstPostContentSnapshot() {
        long presented = 0x2cfL;
        long[] draws = {0L, 2L, 0L, 0L};
        long[] images = {presented, presented, presented, presented};
        long[] lane3Snaps = {100L, 130L, 160L, 190L};
        // The first post-content window begins at snapshot 160, so the
        // post-content ordinals are (160, now].
        assertEquals(160L, Discrim1494PresentProbe.k24PostContentOrdinalFloor(
                draws, images, lane3Snaps, 4, presented));
    }

    @Test
    void armsTextKeepsOnlyPostContentOrdinals() {
        long[] ordinals = {150L, 161L, 200L, 231L};
        boolean[] main = {true, true, false, true};
        boolean[] held = {false, true, false, false};
        String[] topology = {"TRIANGLES", "TRIANGLE_STRIP", "TRIANGLES", "TRIANGLES"};
        int[] counts = {3, 4, 6, 3};
        boolean[] indexed = {false, false, true, false};
        boolean[] depthTest = {true, true, false, true};
        boolean[] blend = {false, false, true, false};
        int[] masks = {15, 15, 7, 15};
        int[] targets = {0, 0, 42, 0};
        // Floor 160, now 230: ordinals 150 (pre-content) and 231 (past the
        // audit snapshot) fall out; 161 (held main) and 200 (side) remain.
        assertEquals("161:main:held:TRIANGLE_STRIP:vtx4:dt=1:blend=0:mask=15:rt=0,"
                + "200:side:direct:TRIANGLES:idx6:dt=0:blend=1:mask=7:rt=42",
                Discrim1494PresentProbe.k24ArmsText(ordinals, main, held, topology, counts,
                        indexed, depthTest, blend, masks, targets, 4, 160L, 230L));
    }

    @Test
    void armsTextNoneWithoutContentWindow() {
        long[] ordinals = {161L};
        boolean[] main = {true};
        boolean[] held = {false};
        String[] topology = {"TRIANGLES"};
        int[] counts = {3};
        boolean[] indexed = {false};
        boolean[] depthTest = {true};
        boolean[] blend = {false};
        int[] masks = {15};
        int[] targets = {0};
        assertEquals("NONE", Discrim1494PresentProbe.k24ArmsText(ordinals, main, held,
                topology, counts, indexed, depthTest, blend, masks, targets, 1, -1L, 230L));
    }

    @Test
    void heldMarkLandsOnMatchingOrdinal() {
        Discrim1494PresentProbe.applyK24Lane3Draw(9001L, true, "TRIANGLES", 4, false,
                true, false, 15, 0);
        Discrim1494PresentProbe.applyK24Lane3Draw(9002L, true, "TRIANGLES", 4, false,
                true, false, 15, 0);
        Discrim1494PresentProbe.applyK24Lane3Held(9001L);
        // Read back through the live ring: only the entry whose ordinal
        // was marked carries held; the other stays direct.
        assertEquals("9001:main:held:TRIANGLES:vtx4:dt=1:blend=0:mask=15:rt=0,"
                + "9002:main:direct:TRIANGLES:vtx4:dt=1:blend=0:mask=15:rt=0",
                Discrim1494PresentProbe.k24RingText(9000L, 9002L));
    }
}
