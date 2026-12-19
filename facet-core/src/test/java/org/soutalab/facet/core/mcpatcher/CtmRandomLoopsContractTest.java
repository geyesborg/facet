package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.Test;

/**
 * {@code randomLoops=} of {@code method=random}: extra hash rounds on the
 * position hash, so a pack can decorrelate neighbouring picks. Absent or 0 keeps
 * the picks of every existing pack bit for bit; a garbled, negative or oversized
 * value refuses the rule instead of picking differently than the pack asked.
 */
class CtmRandomLoopsContractTest {

    private static McPatcherPackScanner.Result scan(String extra) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                ("method=random\ntiles=0-7\nmatchBlocks=stone\n" + extra + "\n").getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static ScannedCtmRule rule(String extra) throws IOException {
        var result = scan(extra);
        assertEquals(1, result.index().ctmRules().size(), extra);
        return result.index().ctmRules().get(0);
    }

    private static int[] sequence(CtmRule rule) {
        int[] picks = new int[64];
        for (int i = 0; i < picks.length; i++) {
            picks[i] = rule.randomSlot(i, 64, 3 * i, 2, 7L);
        }
        return picks;
    }

    @Test
    void absentAndZeroKeepTodaysPicksBitForBit() throws IOException {
        CtmRule absent = rule("").rule();
        CtmRule zero = rule("randomLoops=0").rule();
        assertEquals(0, absent.randomLoops());
        assertEquals(0, zero.randomLoops());
        for (int i = 0; i < 64; i++) {
            long hash = WeightedRandomPicker.positionHash(i, 64, 3 * i, 2, 7L);
            int expected = WeightedRandomPicker.pick(absent.weights(), hash);
            assertEquals(expected, absent.randomSlot(i, 64, 3 * i, 2, 7L));
            assertEquals(expected, zero.randomSlot(i, 64, 3 * i, 2, 7L));
        }
    }

    @Test
    void loopsAreDeterministicAndChangeTheSequence() throws IOException {
        CtmRule none = rule("").rule();
        CtmRule one = rule("randomLoops=1").rule();
        CtmRule three = rule("randomLoops=3").rule();
        assertEquals(1, one.randomLoops());
        assertEquals(3, three.randomLoops());
        assertTrue(java.util.Arrays.equals(sequence(one), sequence(one)), "same loops, same picks");
        assertNotEquals(java.util.Arrays.toString(sequence(none)), java.util.Arrays.toString(sequence(one)));
        assertNotEquals(java.util.Arrays.toString(sequence(one)), java.util.Arrays.toString(sequence(three)));
        for (int slot : sequence(three)) {
            assertTrue(slot >= 0 && slot < 8, "a pick stays inside the tile list");
        }
    }

    @Test
    void theTileSelectorHonoursTheLoops() throws IOException {
        ScannedCtmRule none = rule("");
        ScannedCtmRule looped = rule("randomLoops=2");
        boolean differs = false;
        for (int i = 0; i < 64; i++) {
            int a = CtmTileSelector.select(none, 0, i, 64, i, 2, 7L, 0, 0);
            int b = CtmTileSelector.select(looped, 0, i, 64, i, 2, 7L, 0, 0);
            assertEquals(none.rule().randomSlot(i, 64, i, 2, 7L), a);
            assertEquals(looped.rule().randomSlot(i, 64, i, 2, 7L), b);
            differs |= a != b;
        }
        assertTrue(differs, "the selector's picks follow the loop count");
    }

    @Test
    void garbledNegativeOrOversizedValuesRefuseTheRule() throws IOException {
        for (String bad : new String[] {"randomLoops=abc", "randomLoops=-1", "randomLoops=17", "randomLoops=1.5",
                "randomLoops=", "randomLoops=2147483648"}) {
            var result = scan(bad);
            assertEquals(0, result.index().ctmRules().size(), bad);
            assertEquals(1, result.skipped().size(), bad);
        }
    }

    @Test
    void theCapIsAccepted() throws IOException {
        assertEquals(CtmRule.MAX_RANDOM_LOOPS, rule("randomLoops=" + CtmRule.MAX_RANDOM_LOOPS).rule().randomLoops());
    }
}
