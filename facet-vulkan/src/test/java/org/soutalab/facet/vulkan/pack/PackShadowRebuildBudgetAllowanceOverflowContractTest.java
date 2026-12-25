/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A huge rebuild cap must not wrap the adaptive allowance negative. The cap
 * comes from {@code -Dfacet.vulkan.packShadowRebuildCap}, which accepts any
 * positive int, and the allowance starts at the cap. Growing it by a quarter
 * after a cheap window used to add the quarter before clamping to the cap, so
 * an allowance near {@link Integer#MAX_VALUE} wrapped negative and the clamp
 * kept the negative value: budgeted rebuilds then deferred for good, because
 * a window with no rebuilds carries no signal to adapt the allowance back.
 */
final class PackShadowRebuildBudgetAllowanceOverflowContractTest {

    private static void runFrames(PackShadowRebuildBudget budget, long firstFrame, int frames) {
        for (int i = 0; i < frames; i++) {
            budget.beginFrame(firstFrame + i);
        }
    }

    /** One cheap rebuild, then roll the window: the growth step runs. */
    private static void cheapWindow(PackShadowRebuildBudget budget, long firstFrame) {
        budget.beginFrame(firstFrame);
        budget.noteRebuild(100_000L);
        runFrames(budget, firstFrame + 1, PackShadowRebuildBudget.WINDOW_FRAMES);
    }

    @Test
    void cheapWindowAtMaxCapKeepsAllowanceAtCap() {
        PackShadowRebuildBudget budget =
                new PackShadowRebuildBudget(Integer.MAX_VALUE, 6_000_000L);
        cheapWindow(budget, 1L);
        assertEquals(Integer.MAX_VALUE, budget.allowance());
        assertTrue(budget.rebuildAllowed());
    }

    @Test
    void cheapWindowAtTwoBillionCapKeepsAllowanceAtCap() {
        PackShadowRebuildBudget budget =
                new PackShadowRebuildBudget(2_000_000_000, 6_000_000L);
        cheapWindow(budget, 1L);
        assertEquals(2_000_000_000, budget.allowance());
        // Quiet windows carry no adaptation signal, so a wrapped allowance
        // would stay wrapped; the allowance must still admit rebuilds here.
        runFrames(budget, 100L, PackShadowRebuildBudget.WINDOW_FRAMES * 2);
        assertEquals(2_000_000_000, budget.allowance());
        assertTrue(budget.rebuildAllowed());
    }

    @Test
    void growthFromHalvedHugeAllowanceStillAddsAQuarter() {
        PackShadowRebuildBudget budget =
                new PackShadowRebuildBudget(Integer.MAX_VALUE, 1_000_000L);
        budget.beginFrame(1L);
        budget.noteRebuild(900_000L);
        budget.noteRebuild(900_000L);
        runFrames(budget, 2L, PackShadowRebuildBudget.WINDOW_FRAMES);
        assertEquals(Integer.MAX_VALUE / 2, budget.allowance());
        cheapWindow(budget, 100L);
        assertEquals(Integer.MAX_VALUE / 2 + (Integer.MAX_VALUE / 2) / 4, budget.allowance());
    }

    @Test
    void ordinaryGrowthTowardCapIsUnchanged() {
        PackShadowRebuildBudget budget = new PackShadowRebuildBudget(8, 4_000_000L);
        budget.beginFrame(1L);
        budget.noteRebuild(2_000_000L);
        budget.noteRebuild(2_000_000L);
        budget.noteRebuild(2_000_000L);
        budget.noteRebuild(2_000_000L);
        runFrames(budget, 2L, PackShadowRebuildBudget.WINDOW_FRAMES);
        assertEquals(4, budget.allowance());
        cheapWindow(budget, 100L);
        assertEquals(5, budget.allowance());
    }
}
