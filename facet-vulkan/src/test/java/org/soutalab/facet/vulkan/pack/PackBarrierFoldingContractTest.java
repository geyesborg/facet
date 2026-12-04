package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * q-facet-v041-0032 (the R1 seat): a stage that both samples and writes a
 * non-ping-pong target accumulates two transitions for one image inside a
 * single flush window - measured on the real packs: BSL v10.1.8's
 * gbuffers_weather samples depthtex0, the translucent G-buffer half's depth
 * output, and depth targets never ping-pong. The pending set folds such a
 * chaining pair into one transition; these tests pin the fold's shape.
 * Layouts and masks are opaque ints/longs here: the fold is a list
 * transformation, exercised without a Vulkan device.
 */
class PackBarrierFoldingContractTest {

    private static final int COLOR = 1;
    private static final int DEPTH = 2;

    private static PackAttachments.PendingBarrier barrier(long image, int aspect, int levels,
                                                          int oldLayout, int newLayout,
                                                          long srcStage, int srcAccess,
                                                          long dstStage, int dstAccess) {
        return new PackAttachments.PendingBarrier(image, aspect, 0, levels, oldLayout, newLayout,
                srcStage, srcAccess, dstStage, dstAccess);
    }

    @Test
    void chainingPairFoldsIntoOneTransition() {
        List<PackAttachments.PendingBarrier> pending = new ArrayList<>();
        // depthtex0 in BSL's translucent half: attachment -> sampled (the
        // stage's input transition), then sampled -> attachment (its output
        // transition), one flush window, no command in between.
        PackAttachments.appendFolded(pending, barrier(7, DEPTH, 1, 100, 200, 1L, 10, 2L, 20));
        PackAttachments.appendFolded(pending, barrier(7, DEPTH, 1, 200, 100, 2L, 20, 1L, 10));
        assertEquals(1, pending.size(), "the pair collapses to one barrier");
        PackAttachments.PendingBarrier folded = pending.get(0);
        assertEquals(100, folded.oldLayout(), "from the first transition's layout");
        assertEquals(100, folded.newLayout(), "a round trip folds to an equal-layout barrier");
        assertEquals(1L, folded.srcStageMask(), "the first entry's source stage survives");
        assertEquals(10, folded.srcAccessMask(), "the first entry's source access survives");
        assertEquals(1L, folded.dstStageMask(), "the second entry's destination stage survives");
        assertEquals(10, folded.dstAccessMask(), "the second entry's destination access survives");
    }

    @Test
    void chainingPairFoldsAcrossOtherImages() {
        List<PackAttachments.PendingBarrier> pending = new ArrayList<>();
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 100, 200, 1L, 10, 2L, 20));
        PackAttachments.appendFolded(pending, barrier(9, COLOR, 1, 100, 300, 1L, 10, 3L, 30));
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 200, 400, 2L, 20, 4L, 40));
        assertEquals(2, pending.size(), "the other image's barrier is untouched");
        PackAttachments.PendingBarrier folded = pending.get(0);
        assertEquals(100, folded.oldLayout());
        assertEquals(400, folded.newLayout(), "to the last transition's layout");
        assertEquals(4L, folded.dstStageMask());
        assertEquals(40, folded.dstAccessMask());
        assertEquals(300, pending.get(1).newLayout(), "the interleaved barrier keeps its place");
    }

    @Test
    void nonChainingTransitionsStaySeparate() {
        List<PackAttachments.PendingBarrier> pending = new ArrayList<>();
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 100, 200, 1L, 10, 2L, 20));
        // The tracked layout cannot produce this pair in practice (the second
        // transition's old layout is not the first's new layout); the fold
        // must refuse it rather than guess.
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 300, 400, 3L, 30, 4L, 40));
        assertEquals(2, pending.size());
    }

    @Test
    void differentRangeDoesNotFold() {
        List<PackAttachments.PendingBarrier> pending = new ArrayList<>();
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 4, 100, 200, 1L, 10, 2L, 20));
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 200, 100, 2L, 20, 1L, 10));
        assertEquals(2, pending.size(), "a per-level entry never folds with a whole-image one");
    }

    @Test
    void foldStopsAtTheLatestEntryForTheImage() {
        List<PackAttachments.PendingBarrier> pending = new ArrayList<>();
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 100, 200, 1L, 10, 2L, 20));
        PackAttachments.appendFolded(pending, barrier(7, DEPTH, 1, 200, 300, 2L, 20, 3L, 30));
        // A later colour transition chains with the depth entry's layout but
        // not its aspect: no fold, and the scan must not reach past the depth
        // entry to the older colour one.
        PackAttachments.appendFolded(pending, barrier(7, COLOR, 1, 300, 100, 3L, 30, 1L, 10));
        assertEquals(3, pending.size());
        assertEquals(200, pending.get(0).newLayout(), "the oldest entry is never rewritten");
    }
}
