package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code -Dfacet.terrain.greedy} K2 arm in the shared switch grammar: {@code 0} and
 * {@code false} (any case, ASCII-padded) disable greedy merging; absent, on-spellings and
 * unrecognised values leave it on, so the leg arm can only turn merging off and never
 * forces it on over the settings seat. Both production readers ask
 * {@link MesherOptions#greedyPropertyDisables()}; this drives the pure grammar seam that
 * question latches at class init, and the pack-OFF options built from one arm answer.
 */
class MesherOptionsGreedyPropertyGrammarContractTest {

    @Test
    void offSpellingsDisableGreedyMerging() {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            assertTrue(MesherOptions.greedyPropertyDisables(value),
                    "'" + value + "' must disable greedy merging");
            MesherOptions off = MesherOptions.packOffForGreedyArm(
                    MesherOptions.greedyPropertyDisables(value));
            assertFalse(off.greedyEnabled(), "'" + value + "'");
            assertEquals(MesherOptions.PACK_OFF.leafMode(), off.leafMode());
            assertEquals(MesherOptions.PACK_OFF.packInUse(), off.packInUse());
            assertEquals(MesherOptions.PACK_OFF.requirements(), off.requirements());
        }
    }

    @Test
    void absentOnAndUnrecognisedValuesLeaveGreedyMergingOn() {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            assertFalse(MesherOptions.greedyPropertyDisables(value),
                    "'" + value + "' must not disable greedy merging");
            assertSame(MesherOptions.PACK_OFF, MesherOptions.packOffForGreedyArm(
                    MesherOptions.greedyPropertyDisables(value)),
                    "'" + value + "'");
        }
    }

    @Test
    void armAnswerIsLatchedOnceNotReReadPerSectionBuild() throws Exception {
        // #1822 seat 39: the driver asks greedyPropertyDisables() for
        // every section build it issues, so the launch-time arm must
        // resolve once into a static-final latch instead of a
        // synchronized System.getProperty lookup plus parse per section.
        // Structural pin (the seat is the driver's build issue): the
        // latch field exists, is static final, and is exactly what
        // greedyPropertyDisables() returns.
        java.lang.reflect.Field latch =
                MesherOptions.class.getDeclaredField("GREEDY_PROPERTY_DISABLES");
        int modifiers = latch.getModifiers();
        assertTrue(java.lang.reflect.Modifier.isStatic(modifiers),
                "GREEDY_PROPERTY_DISABLES must be static");
        assertTrue(java.lang.reflect.Modifier.isFinal(modifiers),
                "GREEDY_PROPERTY_DISABLES must be final");
        latch.setAccessible(true);
        assertEquals(latch.getBoolean(null), MesherOptions.greedyPropertyDisables(),
                "greedyPropertyDisables() must return the latched value");
        assertEquals(MesherOptions.packOffForGreedyArm(latch.getBoolean(null)),
                MesherOptions.packOffFromProperty(),
                "packOffFromProperty() must build from the same latch");
    }
}
