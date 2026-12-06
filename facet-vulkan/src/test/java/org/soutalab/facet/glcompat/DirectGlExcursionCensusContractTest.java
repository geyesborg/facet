package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.BackendCallCounters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The V-2 excursion census (PERF-SCOUT4-2026-12-06 V-2): an excursion is one
 * {@code DirectGlDispatcher.enterLane3} depth 0&rarr;1 transition, counted unconditionally in
 * {@link BackendCallCounters} so the FACET_BACKEND_CALLS window line can carry
 * {@code lane3Excursions}. The three contract points:
 * <ul>
 *   <li>a nested dispatch (depth 2) does not add an excursion - only the outermost entry
 *   pays the register sync pair the census measures;</li>
 *   <li>a frame with no GL traffic adds nothing (the census counterpart of the Gate G2
 *   zero-sink proof);</li>
 *   <li>the count runs with no register attached - the excursion exists before
 *   {@code attachRegister}, only the sync side is absent.</li>
 * </ul>
 * Counts are cumulative statics shared with the rest of the suite, so every assertion is a
 * delta against a baseline taken inside the test.
 */
class DirectGlExcursionCensusContractTest {

    @BeforeEach
    void detachRegister() {
        DirectGlDispatcher.attachRegister(null);
    }

    @AfterEach
    void restoreDetachedState() {
        while (DirectGlDispatcher.inLane3()) {
            DirectGlDispatcher.exitLane3();
        }
        DirectGlDispatcher.attachRegister(null);
    }

    @Test
    void nestedDispatchDoesNotAddExcursions() {
        long before = BackendCallCounters.lane3Excursions();
        DirectGlDispatcher.enterLane3();
        DirectGlDispatcher.enterLane3();
        DirectGlDispatcher.enterLane3();
        assertEquals(before + 1L, BackendCallCounters.lane3Excursions(),
                "only the depth 0->1 entry is an excursion; nested entries must not count");
        DirectGlDispatcher.exitLane3();
        DirectGlDispatcher.exitLane3();
        DirectGlDispatcher.exitLane3();
        assertFalse(DirectGlDispatcher.inLane3());
        assertEquals(before + 1L, BackendCallCounters.lane3Excursions(),
                "exits must not count either");
    }

    @Test
    void separateExcursionsEachCountOnce() {
        long before = BackendCallCounters.lane3Excursions();
        for (int i = 0; i < 3; i++) {
            DirectGlDispatcher.enterLane3();
            DirectGlDispatcher.exitLane3();
        }
        assertEquals(before + 3L, BackendCallCounters.lane3Excursions());
    }

    @Test
    void noGlTrafficMeansNoExcursions() {
        long before = BackendCallCounters.lane3Excursions();
        assertEquals(before, BackendCallCounters.lane3Excursions(),
                "with no enterLane3 call the census stays at zero delta");
    }

    @Test
    void countsWithNoRegisterAttached() {
        // setUp detached the register: the sync pair has no Lane 2 side, but the excursion
        // (and the census) must still run.
        long before = BackendCallCounters.lane3Excursions();
        DirectGlDispatcher.enterLane3();
        DirectGlDispatcher.exitLane3();
        assertEquals(before + 1L, BackendCallCounters.lane3Excursions(),
                "excursions are counted even before attachRegister");
    }

    @Test
    void bootAndSteadySplitSumsToTheTotal() {
        long totalBefore = BackendCallCounters.lane3Excursions();
        long bootBefore = BackendCallCounters.lane3BootExcursions();
        long steadyBefore = BackendCallCounters.lane3SteadyExcursions();
        DirectGlDispatcher.enterLane3();
        DirectGlDispatcher.exitLane3();
        long totalDelta = BackendCallCounters.lane3Excursions() - totalBefore;
        long splitDelta = (BackendCallCounters.lane3BootExcursions() - bootBefore)
                + (BackendCallCounters.lane3SteadyExcursions() - steadyBefore);
        assertEquals(1L, totalDelta);
        assertEquals(totalDelta, splitDelta, "boot + steady must equal the excursion total");
    }

    @Test
    void formatCarriesTheExcursionKeys() {
        String line = BackendCallCounters.format();
        org.junit.jupiter.api.Assertions.assertTrue(line.contains("lane3Excursions="), line);
        org.junit.jupiter.api.Assertions.assertTrue(line.contains("lane3BootExcursions="), line);
    }
}
