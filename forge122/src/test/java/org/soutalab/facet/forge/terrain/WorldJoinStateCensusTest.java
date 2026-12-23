package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1878 U4 census's pure core: the join-relative mark schedule and the
 * line format. These execute the production code path (the schedule and
 * the formatter are device-free statics); the Minecraft-side snapshot read
 * is a thin field read beside them and carries no logic to judge here.
 */
class WorldJoinStateCensusTest {

    @Test
    void legArmingSpellingsEnableTheCensus() {
        // The spellings legs arm instruments with (DebugProps): the previous
        // exact-"true" read kept the census off for every one but "true".
        for (String value : new String[]{"true", "TRUE", "True", "1", " true ",
                "\t1\n", "\u000btrue\f"}) {
            assertTrue(WorldJoinStateCensus.censusEnabled(value),
                    "'" + value + "' must arm the census");
        }
    }

    @Test
    void absentOffAndUnrecognisedValuesKeepTheCensusOff() {
        for (String value : new String[]{null, "false", "FALSE", "0", " false ",
                "yes", "garbage", "", "  ", "01", "2", "\u0001true", "true\u0001",
                "\u00a0true\u00a0", "tru\u0435"}) {
            assertFalse(WorldJoinStateCensus.censusEnabled(value),
                    "'" + value + "' must not arm the census");
        }
    }

    @Test
    void firstMarkIsDueImmediatelyAndOnlyOnce() {
        assertEquals(0, WorldJoinStateCensus.dueMark(0L, 0));
        assertEquals(-1, WorldJoinStateCensus.dueMark(0L, 0b001));
    }

    @Test
    void lossIntervalMarkIsDueAtTenSecondsNotBefore() {
        assertEquals(-1, WorldJoinStateCensus.dueMark(9_999L, 0b001));
        assertEquals(1, WorldJoinStateCensus.dueMark(10_000L, 0b001));
        assertEquals(-1, WorldJoinStateCensus.dueMark(10_000L, 0b011));
    }

    @Test
    void windowCloseMarkIsDueAtThirtySeconds() {
        assertEquals(2, WorldJoinStateCensus.dueMark(30_000L, 0b011));
        assertEquals(-1, WorldJoinStateCensus.dueMark(60_000L, 0b111));
    }

    @Test
    void aLateFirstPollEmitsTheEarliestMissedMarkFirst() {
        // Marks stay in order even if the first poll lands past two marks:
        // the reader reconstructs the join pole from the earliest mark.
        assertEquals(0, WorldJoinStateCensus.dueMark(31_000L, 0));
        assertEquals(1, WorldJoinStateCensus.dueMark(31_000L, 0b001));
    }

    @Test
    void lineCarriesTheWholeU4Pole() {
        String line = WorldJoinStateCensus.formatLine(1, 10_004L,
                -253.4, 112.5, 794.4, 108, 0, 81, 132, 17, 1, 4213L);
        assertEquals("FACET_WORLDSTATE_CENSUS mark=join+10s elapsedMs=10004 "
                + "pos=(-253.4, 112.5, 794.4) entityId=108 dimension=0 loadedChunks=81 "
                + "entities=132 tileEntities=17 playerEntities=1 worldTime=4213", line);
    }
}
