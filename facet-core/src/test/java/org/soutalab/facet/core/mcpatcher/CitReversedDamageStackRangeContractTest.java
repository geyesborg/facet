package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A reversed closed CIT range ({@code damage=20-10}) names the same
 * interval as {@code 10-20}: overspan enchantment ranges already
 * normalise their ends, Mob {@code heights.N} ranges take min/max, and
 * {@link TileRange} expands descending ranges. Storing the ends as
 * written made the interval empty, so the rule installed and silently
 * never matched.
 */
class CitReversedDamageStackRangeContractTest {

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
    void reversedDamageRangeMatchesItsInterval() {
        String text = ARMOR + "damage=20-10\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "r");
        assertEquals(10, rule.damageMin());
        assertEquals(20, rule.damageMax());
        for (int hit : new int[]{10, 15, 20}) {
            assertTrue(CitMatcher.matches(rule, chest(hit, 1)), "damage " + hit);
        }
        for (int miss : new int[]{9, 21}) {
            assertFalse(CitMatcher.matches(rule, chest(miss, 1)), "damage " + miss);
        }
    }

    @Test
    void reversedStackRangeAndPercentRangeMatchTheirIntervals() {
        String text = ARMOR + "stackSize=64-16\ndamage=50-10%\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "r");
        // 400 max damage: 100 damage is 25%, inside 10-50.
        assertTrue(CitMatcher.matches(rule, chest(100, 16)));
        assertTrue(CitMatcher.matches(rule, chest(100, 64)));
        assertFalse(CitMatcher.matches(rule, chest(100, 15)));
        assertFalse(CitMatcher.matches(rule, chest(20, 32)), "5% is below the band");
    }

    @Test
    void forwardAndOpenRangesAreUnchanged() {
        CitRule rule = CitRule.parse(props(ARMOR + "damage=10-20\nstackSize=2-\n"), "r");
        assertTrue(CitMatcher.matches(rule, chest(15, 3)));
        assertFalse(CitMatcher.matches(rule, chest(21, 3)));
        assertFalse(CitMatcher.matches(rule, chest(15, 1)));
    }
}
