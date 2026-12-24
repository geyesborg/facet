package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code enchantments=} is the primary era name list (short or
 * {@code minecraft:}-full) and {@code enchantmentIDs=} its legacy alias, which
 * the era template also allows names in. Vanilla names map onto the fixed
 * 1.12.2 numeric ids the id matcher already uses; a namespaced modded name
 * is carried by registry name (see CitModdedEnchantmentNameContractTest),
 * while a bare unknown name refuses the whole rule instead of being dropped.
 */
class CitEnchantmentNamesContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static CitRule rule(String extra) {
        McPatcherProperties props = McPatcherProperties.parse(ARMOR + extra);
        assertNull(CitRule.refusal(props), extra);
        return CitRule.parse(props, "r");
    }

    private static CitItemView chest(Map<Integer, Integer> enchantments) {
        return new CitItemView("minecraft:diamond_chestplate", 0, 400, 1, enchantments, Map.of());
    }

    @Test
    void shortAndFullNamesMapOntoTheIdMatcher() {
        CitRule rule = rule("enchantments=minecraft:silk_touch sharpness smite\n");
        assertEquals(List.of(33, 16, 17), rule.enchantmentIds());
        assertFalse(CitMatcher.matches(rule, chest(Map.of())), "unenchanted must not match");
        assertFalse(CitMatcher.matches(rule, chest(Map.of(33, 1, 16, 5))), "smite missing");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(33, 1, 16, 5, 17, 2))));
    }

    @Test
    void namesInTheLegacyAliasAndMixedWithNumbers() {
        // Era template example: enchantmentIDs=flame minecraft:fire_aspect.
        CitRule rule = rule("enchantmentIDs=flame minecraft:fire_aspect 0\n");
        assertEquals(List.of(50, 20, 0), rule.enchantmentIds());
        assertTrue(CitMatcher.matches(rule, chest(Map.of(50, 1, 20, 2, 0, 4))));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(50, 1, 20, 2))));
    }

    @Test
    void levelsPairByPositionWithNames() {
        CitRule rule = rule("enchantments=protection thorns\nenchantmentLevels=3 1\n");
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 2, 7, 3))), "protection below 3");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 3, 7, 1))));
    }

    @Test
    void curseAndLateIdsResolve() {
        CitRule rule = rule("enchantments=binding_curse mending vanishing_curse\n");
        assertEquals(List.of(10, 70, 71), rule.enchantmentIds());
    }

    @Test
    void modernSpellingsOfRenamedEnchantmentsResolveToTheSameIds() {
        // 1.13 renamed sweeping/binding_curse/vanishing_curse; a modern
        // pack naming sweeping_edge/curse_of_binding/curse_of_vanishing
        // refused the whole rule as not a vanilla name.
        CitRule rule = rule(
                "enchantments=minecraft:sweeping_edge curse_of_binding curse_of_vanishing\n");
        assertEquals(List.of(22, 10, 71), rule.enchantmentIds());
        assertTrue(CitMatcher.matches(rule, chest(Map.of(22, 3, 10, 1, 71, 1))));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(22, 3, 10, 1))),
                "curse_of_vanishing missing");
        CitRule alias = rule("enchantmentIDs=sweeping_edge\n");
        assertEquals(List.of(22), alias.enchantmentIds());
    }

    @Test
    void unknownBareAndBlankNamesRefuseWhole() {
        for (String extra : List.of(
                "enchantments=protection warding\n",
                "enchantmentIDs=warding\n",
                "enchantments=\n",
                "enchantments=protection\nenchantmentIDs=0\n")) {
            String reason = CitRule.refusal(McPatcherProperties.parse(ARMOR + extra));
            assertNotNull(reason, extra);
        }
        String reason = CitRule.refusal(
                McPatcherProperties.parse(ARMOR + "enchantments=warding\n"));
        assertTrue(reason.contains("warding"), reason);
    }

    @Test
    void numericIdsAndRangesAreUnchanged() {
        CitRule rule = rule("enchantmentIDs=0 16-17\nenchantmentLevels=2\n");
        assertEquals(List.of(0, 16, 17), rule.enchantmentIds());
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 4, 16, 5, 17, 1))));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 1, 16, 5, 17, 1))));
    }
}
