package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Unclassified bracket variants (q-facet-v040-0682): the emit walk's
 * per-section brackets (tdsWalk*, tdsEmitPlanCopy) never name a world
 * section, so their begin/end skip the classification switch that begin()
 * runs unconditionally before the enabled check. The variants must leave
 * every world-section depth untouched - including for a name the switch
 * WOULD classify, which is exactly why callers may only use them for
 * names that never classify.
 */
class UnclassifiedBracketTest {

    /** Same latch guard as BlockEntitiesSectionTest: set the pass-split
     *  route's properties before this class's first touch of the timings. */
    private static String previousSplit;
    private static String previousMaster;

    @BeforeAll static void latchThePassSplitRouteOpen() {
        previousSplit = System.getProperty("facet.vulkan.passSplit");
        previousMaster = System.getProperty("facet.validation");
        System.setProperty("facet.vulkan.passSplit", "true");
        System.setProperty("facet.validation", "true");
    }

    @AfterAll static void restoreProperties() {
        restore("facet.vulkan.passSplit", previousSplit);
        restore("facet.validation", previousMaster);
    }

    private static void restore(String name, String previous) {
        if (previous == null) System.clearProperty(name);
        else System.setProperty(name, previous);
    }

    @Test void unclassifiedBracketNeverOpensAWorldSection() {
        assertFalse(FramePassTimings.skySectionActive());
        // "sky" is a name the classification switch does classify; the
        // variant must skip that step entirely, which is the whole point -
        // and the reason real section names must keep using begin().
        FramePassTimings.beginUnclassified("sky");
        try {
            assertFalse(FramePassTimings.skySectionActive());
        } finally {
            FramePassTimings.endUnclassified("sky");
        }
        assertFalse(FramePassTimings.skySectionActive());
    }

    @Test void walkBracketNamesLeaveEverySectionUntouched() {
        FramePassTimings.beginUnclassified("tdsWalkFetch");
        FramePassTimings.beginUnclassified("tdsEmitPlanCopy");
        try {
            assertFalse(FramePassTimings.skySectionActive());
            assertFalse(FramePassTimings.entitiesSectionActive());
            assertFalse(FramePassTimings.blockEntitiesSectionActive());
        } finally {
            FramePassTimings.endUnclassified("tdsEmitPlanCopy");
            FramePassTimings.endUnclassified("tdsWalkFetch");
        }
    }

    @Test void classifiedBracketStillClassifies() {
        assertFalse(FramePassTimings.skySectionActive());
        FramePassTimings.begin("sky");
        try {
            assertTrue(FramePassTimings.skySectionActive());
        } finally {
            FramePassTimings.end("sky");
        }
        assertFalse(FramePassTimings.skySectionActive());
    }
}
