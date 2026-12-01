package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The sky sub-sections (render-stage subdivision, EXE-08): the Lane 2 capture
 * seat's sub-stage signal inside the {@code sky} world section. The
 * sub-sections are depth counters maintained by the bracket name dispatch,
 * answerable with the timings off - each opens and closes with its bracket,
 * they nest inside the sky section without disturbing it, they are
 * independent of each other, and outside every sub-section the seat reads
 * {@link Lane2CaptureLedger.SkySubStage#NONE} (the dome and the horizon
 * plane's plain sky stage).
 */
class SkySubStageSectionTest {

    /**
     * FramePassTimings latches its harness switches when the class loads, and
     * the test JVM is shared: the same guard as BlockEntitiesSectionTest - set
     * the pass-split route's properties before this class's first touch and
     * restore them after, so the latch holds the value any class would have
     * latched on its own.
     */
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

    private static final String[] NAMES = {"skySunset", "skySun", "skyMoon", "skyStars", "skyVoid"};
    private static final Lane2CaptureLedger.SkySubStage[] STAGES = {
            Lane2CaptureLedger.SkySubStage.SUNSET,
            Lane2CaptureLedger.SkySubStage.SUN,
            Lane2CaptureLedger.SkySubStage.MOON,
            Lane2CaptureLedger.SkySubStage.STARS,
            Lane2CaptureLedger.SkySubStage.VOID};

    @Test void eachSubSectionReportsItsOwnStage() {
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
        for (int i = 0; i < NAMES.length; i++) {
            FramePassTimings.begin(NAMES[i]);
            try {
                assertEquals(STAGES[i], FramePassTimings.skySubStage(),
                        NAMES[i] + " must read as its own sub-stage while open");
            } finally {
                FramePassTimings.end(NAMES[i]);
            }
            assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage(),
                    NAMES[i] + " must read as no sub-stage once closed");
        }
    }

    @Test void subSectionsNestInsideSkyWithoutDisturbingIt() {
        assertFalse(FramePassTimings.skySectionActive());
        FramePassTimings.begin("sky");
        try {
            assertTrue(FramePassTimings.skySectionActive());
            // The dome's seat: inside the sky section, outside every sub-section.
            assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
            FramePassTimings.begin("skySun");
            try {
                assertEquals(Lane2CaptureLedger.SkySubStage.SUN, FramePassTimings.skySubStage());
                assertTrue(FramePassTimings.skySectionActive());
            } finally {
                FramePassTimings.end("skySun");
            }
            assertTrue(FramePassTimings.skySectionActive());
            assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
        } finally {
            FramePassTimings.end("sky");
        }
        assertFalse(FramePassTimings.skySectionActive());
    }

    @Test void aNestedBracketOfTheSameNameKeepsTheSubSectionOpen() {
        FramePassTimings.begin("skyStars");
        try {
            FramePassTimings.begin("skyStars");
            FramePassTimings.end("skyStars");
            assertEquals(Lane2CaptureLedger.SkySubStage.STARS, FramePassTimings.skySubStage());
        } finally {
            FramePassTimings.end("skyStars");
        }
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
    }

    @Test void subSectionsAreFirstClassBracketNames() {
        // Like their sibling sections, the sub-sections are named INSIDE
        // brackets: the begin-calls summary carries them by name.
        String summary = FramePassTimings.passBeginCallsSummary();
        for (String name : NAMES) {
            assertTrue(summary.contains(name + "="),
                    "the begin-calls summary must carry " + name);
        }
    }

    @Test void anUnmatchedEndDoesNotDriveTheDepthNegative() {
        FramePassTimings.end("skyVoid");
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
        FramePassTimings.begin("skyVoid");
        try {
            assertEquals(Lane2CaptureLedger.SkySubStage.VOID, FramePassTimings.skySubStage());
        } finally {
            FramePassTimings.end("skyVoid");
        }
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, FramePassTimings.skySubStage());
    }
}
