package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code damage=} and {@code stackSize=} are lists in the era grammar (the
 * OptiFine CIT template calls them "List of damage values" and "List of
 * stack sizes"): each whitespace token is a value, a closed range or an
 * open {@code a-} form, and the rule matches the union. Every case runs the
 * production parser, refusal seat and matcher.
 */
class CitDamageStackListContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    private static CitItemView chest(int damage, int stackSize) {
        return new CitItemView(
                "minecraft:diamond_chestplate", damage, 400, stackSize, Map.of(), Map.of());
    }

    @Test
    void damageListMatchesTheUnionNotTheHull() {
        String text = ARMOR + "damage=1 3 5-7\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "r");
        assertEquals(1, rule.damageMin(), "hull kept for existing readers");
        assertEquals(7, rule.damageMax());
        for (int hit : new int[]{1, 3, 5, 6, 7}) {
            assertTrue(CitMatcher.matches(rule, chest(hit, 1)), "damage " + hit);
        }
        for (int miss : new int[]{0, 2, 4, 8}) {
            assertFalse(CitMatcher.matches(rule, chest(miss, 1)), "damage " + miss);
        }
    }

    @Test
    void stackSizeListMatchesTheUnionWithOpenEnd() {
        String text = ARMOR + "stackSize=1 4 16-\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "r");
        for (int hit : new int[]{1, 4, 16, 64}) {
            assertTrue(CitMatcher.matches(rule, chest(0, hit)), "stackSize " + hit);
        }
        for (int miss : new int[]{2, 3, 5, 15}) {
            assertFalse(CitMatcher.matches(rule, chest(0, miss)), "stackSize " + miss);
        }
    }

    @Test
    void singleValueAndRangeFormsAreUnchanged() {
        CitRule single = CitRule.parse(props(ARMOR + "damage=10-20\nstackSize=2-\n"), "r");
        assertNull(CitRule.refusal(props(ARMOR + "damage=10-20\nstackSize=2-\n")));
        assertTrue(CitMatcher.matches(single, chest(15, 3)));
        assertFalse(CitMatcher.matches(single, chest(21, 3)));
        assertFalse(CitMatcher.matches(single, chest(15, 1)));
        CitRule absent = CitRule.parse(props(ARMOR), "r");
        assertTrue(CitMatcher.matches(absent, chest(399, 64)), "absent stays unrestricted");
    }

    @Test
    void percentListNeedsDamagePercentageAndStaysInBounds() {
        String text = ARMOR + "damage=0-10 90-100\ndamagePercentage=true\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "r");
        assertTrue(CitMatcher.matches(rule, chest(20, 1)), "5% is in 0-10");
        assertFalse(CitMatcher.matches(rule, chest(200, 1)), "50% is in neither band");
        assertTrue(CitMatcher.matches(rule, chest(380, 1)), "95% is in 90-100");
        // A % suffix on a list token has no era reading and refuses whole.
        assertNotNull(CitRule.refusal(props(ARMOR + "damage=10-20 50%\n")));
        assertNotNull(CitRule.refusal(props(ARMOR + "damage=0-10 90-150\ndamagePercentage=true\n")));
    }

    @Test
    void impossibleListTokensRefuseWhole() {
        assertNotNull(CitRule.refusal(props(ARMOR + "damage=1 -3 5\n")));
        assertNotNull(CitRule.refusal(props(ARMOR + "stackSize=1 0 4\n")));
        assertNotNull(CitRule.refusal(props(ARMOR + "damage=1 abc\n")));
        assertNotNull(CitRule.refusal(props(ARMOR + "stackSize=\n")));
    }
}
