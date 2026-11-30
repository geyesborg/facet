package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The {@code blockEntities} world section (diagnosis T1-1 (1e)): the Lane 2
 * capture seat's TESR classification signal. The section is a depth counter
 * maintained by the bracket name dispatch, answerable with the timings off -
 * it must open and close with the dispatcher's brackets, nest without
 * disturbing the surrounding entities section, and resolve as an inclusive
 * INSIDE bracket name (reported, never subtracted) like its sibling sections.
 */
class BlockEntitiesSectionTest {

    /**
     * FramePassTimings latches its harness switches when the class loads, and
     * the test JVM is shared: the same guard as CloudR3BracketTest - set the
     * pass-split route's properties before this class's first touch and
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

    @Test void sectionOpensAndClosesWithTheBracket() {
        assertFalse(FramePassTimings.blockEntitiesSectionActive());
        FramePassTimings.begin("blockEntities");
        try {
            assertTrue(FramePassTimings.blockEntitiesSectionActive());
            // A nested bracket (the per-TE render inside the batch flush's
            // phase, or the reverse) keeps the section open until both close.
            FramePassTimings.begin("blockEntities");
            FramePassTimings.end("blockEntities");
            assertTrue(FramePassTimings.blockEntitiesSectionActive());
        } finally {
            FramePassTimings.end("blockEntities");
        }
        assertFalse(FramePassTimings.blockEntitiesSectionActive());
    }

    @Test void sectionNestsInsideEntitiesWithoutDisturbingIt() {
        assertFalse(FramePassTimings.entitiesSectionActive());
        FramePassTimings.begin("entities");
        try {
            assertTrue(FramePassTimings.entitiesSectionActive());
            assertFalse(FramePassTimings.blockEntitiesSectionActive());
            FramePassTimings.begin("blockEntities");
            try {
                assertTrue(FramePassTimings.blockEntitiesSectionActive());
                assertTrue(FramePassTimings.entitiesSectionActive());
            } finally {
                FramePassTimings.end("blockEntities");
            }
            assertTrue(FramePassTimings.entitiesSectionActive());
        } finally {
            FramePassTimings.end("entities");
        }
        assertFalse(FramePassTimings.entitiesSectionActive());
        assertFalse(FramePassTimings.blockEntitiesSectionActive());
    }

    @Test void nameResolvesInsideOnly() throws Exception {
        String[] topLevel = (String[]) field(FramePassTimings.class, "TOP_LEVEL");
        String[] inside = (String[]) field(FramePassTimings.class, "INSIDE");
        int index = FramePassTimings.indexOfName("blockEntities");
        assertTrue(index >= topLevel.length,
                "blockEntities must resolve in the INSIDE table, got index " + index);
        assertEquals("blockEntities", inside[index - topLevel.length]);
        for (String top : topLevel) {
            assertNotEquals(top, "blockEntities",
                    "blockEntities must not be a top-level (subtracted) bracket");
        }
        assertTrue(FramePassTimings.passBeginCallsSummary().contains("blockEntities="),
                "blockEntities missing from the bracket list");
    }

    private static Object field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
