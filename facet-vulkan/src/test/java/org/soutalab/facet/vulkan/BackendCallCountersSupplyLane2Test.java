package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The C-10 / C-12 instruments (q-facet-v040-0606): the descriptor-supply monitor split
 * files exactly the values the frontend measured, and the Lane 2 window census separates
 * drawn main draws, drawn shadow draws and skips. Counts are cumulative statics shared
 * with the rest of the suite, so every assertion is a delta against an in-test baseline.
 */
class BackendCallCountersSupplyLane2Test {

    @Test
    void supplySplitFilesTheMeasuredValues() {
        long callsBefore = BackendCallCounters.supplyCalls();
        long waitThisBefore = BackendCallCounters.supplyWaitThisNanos();
        long storeWaitBefore = BackendCallCounters.supplyStoreWaitNanos();
        long storeWorkBefore = BackendCallCounters.supplyStoreWorkNanos();
        BackendCallCounters.noteSupplyFrame(1_000L, 100L, 200L, 300L);
        BackendCallCounters.noteSupplyFrame(2_000L, 0L, 50L, 700L);
        assertEquals(2L, BackendCallCounters.supplyCalls() - callsBefore);
        assertEquals(100L, BackendCallCounters.supplyWaitThisNanos() - waitThisBefore);
        assertEquals(250L, BackendCallCounters.supplyStoreWaitNanos() - storeWaitBefore);
        assertEquals(1_000L, BackendCallCounters.supplyStoreWorkNanos() - storeWorkBefore);
    }

    @Test
    void lane2CensusSplitsMainShadowAndSkips() {
        long mainBefore = BackendCallCounters.lane2WindowDrawsMain();
        long shadowBefore = BackendCallCounters.lane2WindowDrawsShadow();
        long skipsBefore = BackendCallCounters.lane2WindowSkips();
        BackendCallCounters.noteLane2WindowDraw(false);
        BackendCallCounters.noteLane2WindowDraw(false);
        BackendCallCounters.noteLane2WindowDraw(true);
        BackendCallCounters.noteLane2WindowSkip();
        assertEquals(2L, BackendCallCounters.lane2WindowDrawsMain() - mainBefore);
        assertEquals(1L, BackendCallCounters.lane2WindowDrawsShadow() - shadowBefore);
        assertEquals(1L, BackendCallCounters.lane2WindowSkips() - skipsBefore);
    }

    @Test
    void lane2EmitTimeSplitFilesDrawnSeparately() {
        long totalBefore = BackendCallCounters.lane2EmitNanos();
        long drawBefore = BackendCallCounters.lane2EmitDrawNanos();
        BackendCallCounters.noteLane2Emit(400L, true);
        BackendCallCounters.noteLane2Emit(150L, false);
        assertEquals(550L, BackendCallCounters.lane2EmitNanos() - totalBefore);
        assertEquals(400L, BackendCallCounters.lane2EmitDrawNanos() - drawBefore);
    }

    @Test
    void formatCarriesTheNewKeys() {
        String line = BackendCallCounters.format();
        assertTrue(line.contains("supplyCalls="), line);
        assertTrue(line.contains("supplyWaitThisNanos="), line);
        assertTrue(line.contains("supplyStoreWaitNanos="), line);
        assertTrue(line.contains("supplyStoreWorkNanos="), line);
        assertTrue(line.contains("lane2WindowDraws="), line);
        assertTrue(line.contains("lane2WindowShadowDraws="), line);
        assertTrue(line.contains("lane2WindowSkips="), line);
        assertTrue(line.contains("lane2EmitNanos="), line);
        assertTrue(line.contains("lane2EmitDrawNanos="), line);
    }
}
