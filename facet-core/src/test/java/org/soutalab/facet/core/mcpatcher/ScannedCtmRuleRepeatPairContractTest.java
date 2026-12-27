package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The repeat dimensions are one pattern extent or none: the pack scanner
 * clamps both to at least 1, and {@code ModCtmTexture} passes 0 for both
 * on the joined/pillar forms whose method never reads them. Exactly one
 * zero froze a half-pattern no producer builds, and a repeat selector
 * reading it divides by the zero dimension in {@code floorMod} instead of
 * the entry being refused where it freezes. Both-zero and both-positive
 * stay exact, as the neighbouring dimension contract pins.
 */
class ScannedCtmRuleRepeatPairContractTest {

    private static CtmRule grammar() {
        return new CtmRule(CtmRule.Method.REPEAT, List.of(0, 1, 2, 3), CtmRule.Connect.NONE,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, new int[] {1, 1, 1, 1},
                "ctm/rule.properties", true, 1, false, 0, List.of(), 0);
    }

    private static ScannedCtmRule rule(int repeatWidth, int repeatHeight) {
        return new ScannedCtmRule(grammar(), List.of(), repeatWidth, repeatHeight, List.of(),
                "assets/minecraft/mcpatcher/ctm/rule.properties",
                List.of(), false, false);
    }

    @Test
    void zeroWidthWithPositiveHeightIsRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> rule(0, 2));
        assertTrue(e.getMessage().contains("0x2"), e.getMessage());
    }

    @Test
    void positiveWidthWithZeroHeightIsRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> rule(2, 0));
        assertTrue(e.getMessage().contains("2x0"), e.getMessage());
    }

    @Test
    void bothZeroAndBothPositiveStayExact() {
        ScannedCtmRule joined = rule(0, 0);
        assertEquals(0, joined.repeatWidth());
        assertEquals(0, joined.repeatHeight());
        ScannedCtmRule repeat = rule(2, 3);
        assertEquals(2, repeat.repeatWidth());
        assertEquals(3, repeat.repeatHeight());
    }
}
