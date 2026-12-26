package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link CtmRule#randomSlot} is the {@code method=random} pick seat. A
 * scanner-installed rule always carries its tiles/weights tables, a
 * symmetry divisor of 1, 2 or 6 and a {@code randomLoops} in
 * {@code [0, MAX_RANDOM_LOOPS]} (the scanner refuses the rule whole
 * outside it), but a directly built rule can desync every one of those
 * — the existing test dummies already build symmetry 0 with null
 * weights. Such a rule divided by that zero, dereferenced the null
 * table, silently read a negative loop count as 0, or paid an
 * unbounded hash loop per pick. It now mirrors the scanner: no table
 * or an out-of-range loop count picks nothing ({@link TileRange#SKIP}),
 * and a divisor the grammar never produces reads as 1 (faces distinct),
 * exactly as an unknown {@code symmetry=} keyword does. Well-formed
 * picks are unchanged.
 */
class CtmRuleRandomSlotContractTest {

    private static CtmRule rule(int symmetry, int[] weights, List<Integer> tiles, int randomLoops) {
        return new CtmRule(CtmRule.Method.RANDOM, tiles, CtmRule.Connect.BLOCK,
                List.of(), List.of(), List.of("minecraft:stone"), List.of(), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, weights, "test",
                false, symmetry, false, 0, List.of(), randomLoops);
    }

    private static CtmRule rule(int symmetry, int randomLoops) {
        return rule(symmetry, new int[] {3, 1, 2, 1}, List.of(0, 1, 2, 3), randomLoops);
    }

    @Test
    void aDivisorTheGrammarNeverProducesReadsAsFacesDistinct() {
        CtmRule distinct = rule(1, 0);
        for (int symmetry : new int[] {0, -1, 3, 7}) {
            CtmRule desynced = rule(symmetry, 0);
            for (int face = -1; face < 6; face++) {
                for (int i = 0; i < 16; i++) {
                    assertEquals(distinct.randomSlot(i, 64, 3 * i, face, 7L),
                            desynced.randomSlot(i, 64, 3 * i, face, 7L),
                            "symmetry " + symmetry + " face " + face);
                }
            }
        }
    }

    @Test
    void aMissingTablePicksNothing() {
        assertEquals(TileRange.SKIP,
                rule(1, null, List.of(0, 1), 0).randomSlot(1, 64, 2, 2, 7L),
                "null weights");
        assertEquals(TileRange.SKIP,
                rule(1, new int[] {1, 1}, null, 0).randomSlot(1, 64, 2, 2, 7L),
                "null tiles");
    }

    @Test
    void anOutOfRangeLoopCountPicksNothingAndTheCapStillPicks() {
        assertEquals(TileRange.SKIP, rule(1, -1).randomSlot(1, 64, 2, 2, 7L));
        assertEquals(TileRange.SKIP,
                rule(1, CtmRule.MAX_RANDOM_LOOPS + 1).randomSlot(1, 64, 2, 2, 7L));
        int capped = rule(1, CtmRule.MAX_RANDOM_LOOPS).randomSlot(1, 64, 2, 2, 7L);
        assertTrue(capped >= 0 && capped < 4, "the cap itself still picks a slot");
    }

    @Test
    void wellFormedGroupingAndPicksAreUnchanged() {
        int[] weights = {3, 1, 2, 1};
        for (int symmetry : new int[] {1, 2, 6}) {
            CtmRule rule = rule(symmetry, 2);
            for (int face = -1; face < 6; face++) {
                int groupedFace = face < 0 ? 0 : face / symmetry;
                for (int i = 0; i < 16; i++) {
                    int expected = WeightedRandomPicker.pickForPosition(
                            weights, i, 64, 3 * i, groupedFace, 7L, 2);
                    assertEquals(expected, rule.randomSlot(i, 64, 3 * i, face, 7L),
                            "symmetry " + symmetry + " face " + face);
                }
            }
        }
        CtmRule parsed = CtmRule.parse(McPatcherProperties.parse(
                "method=random\ntiles=0-3\nweights=3 1 2 1\nmatchBlocks=stone\n"
                        + "symmetry=opposite\nrandomLoops=2\n"), "test");
        assertEquals(rule(2, 2).randomSlot(5, 64, 9, 3, 7L),
                parsed.randomSlot(5, 64, 9, 3, 7L),
                "a parsed rule picks exactly as before");
    }
}
