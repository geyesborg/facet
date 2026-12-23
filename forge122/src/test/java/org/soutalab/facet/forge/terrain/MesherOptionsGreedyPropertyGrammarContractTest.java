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
 * {@link MesherOptions#greedyPropertyDisables()}; this drives that question and the
 * pack-OFF options built from it.
 */
class MesherOptionsGreedyPropertyGrammarContractTest {

    private static void withProperty(String value, Runnable body) {
        String previous = System.getProperty(MesherOptions.GREEDY_PROPERTY);
        try {
            if (value == null) {
                System.clearProperty(MesherOptions.GREEDY_PROPERTY);
            } else {
                System.setProperty(MesherOptions.GREEDY_PROPERTY, value);
            }
            body.run();
        } finally {
            if (previous == null) {
                System.clearProperty(MesherOptions.GREEDY_PROPERTY);
            } else {
                System.setProperty(MesherOptions.GREEDY_PROPERTY, previous);
            }
        }
    }

    @Test
    void offSpellingsDisableGreedyMerging() {
        for (String value : new String[]{"false", "FALSE", "False", "0", " false ",
                "\tfalse\n", "\u000b0\f"}) {
            withProperty(value, () -> {
                assertTrue(MesherOptions.greedyPropertyDisables(),
                        "'" + value + "' must disable greedy merging");
                MesherOptions off = MesherOptions.packOffFromProperty();
                assertFalse(off.greedyEnabled(), "'" + value + "'");
                assertEquals(MesherOptions.PACK_OFF.leafMode(), off.leafMode());
                assertEquals(MesherOptions.PACK_OFF.packInUse(), off.packInUse());
                assertEquals(MesherOptions.PACK_OFF.requirements(), off.requirements());
            });
        }
    }

    @Test
    void absentOnAndUnrecognisedValuesLeaveGreedyMergingOn() {
        for (String value : new String[]{null, "true", "TRUE", "1", " true ", "yes",
                "garbage", "", "  ", "01", "2", "\u0001false", "false\u0001",
                "\u00a0false\u00a0", "fal\u017fe"}) {
            withProperty(value, () -> {
                assertFalse(MesherOptions.greedyPropertyDisables(),
                        "'" + value + "' must not disable greedy merging");
                assertSame(MesherOptions.PACK_OFF, MesherOptions.packOffFromProperty(),
                        "'" + value + "'");
            });
        }
    }
}
