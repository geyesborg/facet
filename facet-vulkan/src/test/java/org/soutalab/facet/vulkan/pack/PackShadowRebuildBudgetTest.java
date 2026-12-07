/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the harvest B3 rebuild budget ({@link PackShadowRebuildBudget}):
 * the item 328 adaptive allowance, ported from 0.3's {@code TerrainFrameBudget}
 * rebuild discipline to the pack shadow stage's whole-stage rebuild unit.
 */
final class PackShadowRebuildBudgetTest {

    private static void runFrames(PackShadowRebuildBudget budget, long firstFrame, int frames) {
        for (int i = 0; i < frames; i++) {
            budget.beginFrame(firstFrame + i);
        }
    }

    @Test
    void allowanceCapsBudgetedRebuildsPerWindow() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(3, 6_000_000L);
        budget.beginFrame(1L);
        assertTrue(budget.rebuildAllowed());
        budget.noteRebuild(100_000L);
        budget.noteRebuild(100_000L);
        assertTrue(budget.rebuildAllowed());
        budget.noteRebuild(100_000L);
        assertFalse(budget.rebuildAllowed());
        budget.noteDeferredReuse();
        assertEquals(1L, budget.totalDeferredRebuilds());
        assertEquals(3L, budget.totalRebuilds());
    }

    @Test
    void forcedRebuildsNeverConsumeAllowance() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(2, 6_000_000L);
        budget.beginFrame(1L);
        budget.noteForcedRebuild(100_000L);
        budget.noteForcedRebuild(100_000L);
        budget.noteForcedRebuild(100_000L);
        assertTrue(budget.rebuildAllowed());
        assertEquals(3L, budget.totalForcedRebuilds());
    }

    @Test
    void windowRollResetsAllowanceAndAdaptsDownWhenOverTarget() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(4, 1_000_000L);
        budget.beginFrame(1L);
        budget.noteRebuild(900_000L);
        budget.noteRebuild(900_000L);
        // Roll a full window: 1.8 ms of rebuild time over a 1 ms target halves 4 -> 2.
        runFrames(budget, 2L, PackShadowRebuildBudget.WINDOW_FRAMES);
        assertEquals(PackShadowRebuildBudget.MIN_ALLOWANCE, budget.allowance());
        assertEquals(0, budget.rebuildsUsed());
        assertTrue(budget.rebuildAllowed());
    }

    @Test
    void windowRollAdaptsUpWhenUnderQuarterTarget() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(8, 4_000_000L);
        budget.beginFrame(1L);
        budget.noteRebuild(2_000_000L);
        budget.noteRebuild(2_000_000L);
        budget.noteRebuild(2_000_000L);
        budget.noteRebuild(2_000_000L);
        // Spend the allowance down via an over-target window first (8 -> 4).
        runFrames(budget, 2L, PackShadowRebuildBudget.WINDOW_FRAMES);
        assertEquals(4, budget.allowance());
        budget.noteRebuild(100_000L);
        // A cheap window (0.1 ms against a 4 ms target) grows 4 -> 5 toward the cap.
        runFrames(budget, 100L, PackShadowRebuildBudget.WINDOW_FRAMES);
        assertEquals(5, budget.allowance());
    }

    @Test
    void quietWindowLeavesAllowanceUnchanged() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(4, 1_000_000L);
        budget.beginFrame(1L);
        runFrames(budget, 2L, PackShadowRebuildBudget.WINDOW_FRAMES);
        assertEquals(4, budget.allowance());
    }

    @Test
    void snapshotRestoreRoundTripsWindowState() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(3, 6_000_000L);
        budget.beginFrame(7L);
        budget.noteRebuild(50_000L);
        PackShadowRebuildBudget.State state = budget.snapshot();
        budget.noteRebuild(50_000L);
        budget.noteDeferredReuse();
        budget.restore(state);
        assertEquals(1, budget.rebuildsUsed());
        assertEquals(0L, budget.totalDeferredRebuilds());
        assertTrue(budget.rebuildAllowed());
    }
}
