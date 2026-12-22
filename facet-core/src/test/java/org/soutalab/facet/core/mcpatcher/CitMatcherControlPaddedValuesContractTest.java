package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT matcher values pad on ASCII whitespace only: a control pad
 * (FS/GS) on an item id or an {@code nbt.*} {@code range:} spec
 * misses/refuses like the em-space pad already does, instead of
 * landing as the canonical form. Canonical space, tab, VT and FF
 * forms are unchanged. Every case runs the production matcher,
 * normaliser or refusal check.
 */
class CitMatcherControlPaddedValuesContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    @Test
    void controlPaddedItemIdsMiss() {
        assertEquals("\u001Cminecraft:iron_helmet",
                CitMatcher.normalizeId("\u001Cminecraft:iron_helmet"));
        assertEquals("minecraft:iron_helmet\u001D",
                CitMatcher.normalizeId("minecraft:iron_helmet\u001D"));
        assertEquals("\u2003minecraft:iron_helmet",
                CitMatcher.normalizeId("\u2003minecraft:iron_helmet"));
    }

    @Test
    void controlPaddedRangesRefuse() {
        for (String form : new String[] {
                "range:\u001C1", "range:1\u001D", "range:\u20031"}) {
            assertFalse(CitMatcher.nbtConditionMatches(
                    Map.of("n", 1), "n", form), form);
        }
        // The leading pad survives the properties layer, so the rule
        // refuses whole; a trailing pad is the properties seat.
        assertNotNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=range:\u001C1\n")));
        assertNull(CitMatcher.parseRange("\u001C"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", 1), "n", "raw:\u001C"));
    }

    @Test
    void canonicalAsciiFormsUnchanged() {
        assertEquals("minecraft:iron_helmet",
                CitMatcher.normalizeId(" iron_helmet "));
        assertEquals("minecraft:iron_helmet",
                CitMatcher.normalizeId("\tiron_helmet"));
        assertEquals("minecraft:iron_helmet",
                CitMatcher.normalizeId("\u000Biron_helmet"));
        assertEquals("minecraft:iron_helmet",
                CitMatcher.normalizeId("\firon_helmet"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", 1), "n", "range: 1 "));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", 3), "n", "range:\t1-5"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", 1), "n", "range:\u000B1"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", 1), "n", "raw: 1 "));
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.n=range:1\n")));
    }
}
