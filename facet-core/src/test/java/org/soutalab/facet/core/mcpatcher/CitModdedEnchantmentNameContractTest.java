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
 * A namespaced modded enchantment name ({@code somemod:fire}) in
 * {@code enchantments=} / {@code enchantmentIDs=} is honoured by registry
 * name: the consumer resolves the stack's enchantments through the live
 * registry, so the rule matches exactly even though the id is not fixed
 * by the era grammar. Bare unknown names and unknown {@code minecraft:}
 * names still refuse whole, as typo guards.
 */
class CitModdedEnchantmentNameContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static CitRule rule(String extra) {
        McPatcherProperties props = McPatcherProperties.parse(ARMOR + extra);
        assertNull(CitRule.refusal(props), extra);
        return CitRule.parse(props, "r");
    }

    private static CitItemView chest(Map<Integer, Integer> ids, Map<String, Integer> names) {
        return new CitItemView("minecraft:diamond_chestplate", 0, 400, 1, ids, Map.of(), names);
    }

    @Test
    void moddedNameMatchesByRegistryName() {
        CitRule rule = rule("enchantments=examplemod:warding\n");
        assertEquals(Map.of("examplemod:warding", 0), rule.enchantmentNameLevels());
        assertEquals(List.of(), rule.enchantmentIds());
        assertFalse(CitMatcher.matches(rule, chest(Map.of(), Map.of())));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 4), Map.of("minecraft:protection", 4))),
                "a vanilla enchantment is not the modded one");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(), Map.of("examplemod:warding", 1))));
    }

    @Test
    void moddedNamePairsWithItsLevelToken() {
        CitRule rule = rule("enchantments=protection examplemod:warding\nenchantmentLevels=3 2\n");
        assertEquals(List.of(0), rule.enchantmentIds());
        assertEquals(Map.of("examplemod:warding", 2), rule.enchantmentNameLevels());
        assertFalse(CitMatcher.matches(rule,
                chest(Map.of(0, 3), Map.of("examplemod:warding", 1))), "warding below 2");
        assertFalse(CitMatcher.matches(rule,
                chest(Map.of(0, 2), Map.of("examplemod:warding", 2))), "protection below 3");
        assertTrue(CitMatcher.matches(rule,
                chest(Map.of(0, 3), Map.of("examplemod:warding", 2))));
    }

    @Test
    void moddedNameInLegacyAliasMixedWithNumbers() {
        CitRule rule = rule("enchantmentIDs=flame examplemod:warding 0\n");
        assertEquals(List.of(50, 0), rule.enchantmentIds());
        assertTrue(CitMatcher.matches(rule,
                chest(Map.of(50, 1, 0, 4), Map.of("examplemod:warding", 3))));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(50, 1, 0, 4), Map.of())));
    }

    @Test
    void repeatedModdedNameKeepsHighestThreshold() {
        CitRule rule = rule(
                "enchantments=examplemod:warding examplemod:warding\nenchantmentLevels=1 3\n");
        assertEquals(Map.of("examplemod:warding", 3), rule.enchantmentNameLevels());
        assertFalse(CitMatcher.matches(rule, chest(Map.of(), Map.of("examplemod:warding", 2))));
        assertTrue(CitMatcher.matches(rule, chest(Map.of(), Map.of("examplemod:warding", 3))));
    }

    @Test
    void bareUnknownAndUnknownMinecraftNamesStillRefuse() {
        for (String extra : List.of(
                "enchantments=warding\n",
                "enchantments=minecraft:warding\n",
                "enchantments=examplemod:\n",
                "enchantments=:warding\n",
                "enchantments=examplemod:ward:ing\n",
                "enchantmentIDs=minecraft:warding\n")) {
            assertNotNull(CitRule.refusal(McPatcherProperties.parse(ARMOR + extra)), extra);
        }
    }

    @Test
    void nameCaseNormalisesAndRangeTokenThresholdsAtLowEnd() {
        CitRule rule = rule("enchantments=ExampleMod:Warding\nenchantmentLevels=2-4\n");
        assertEquals(Map.of("examplemod:warding", 2), rule.enchantmentNameLevels());
        assertFalse(CitMatcher.matches(rule, chest(Map.of(), Map.of("examplemod:warding", 1))));
        assertTrue(CitMatcher.matches(rule, chest(Map.of(), Map.of("examplemod:warding", 3))));
        assertTrue(CitMatcher.matches(rule, chest(Map.of(), Map.of("examplemod:warding", 5))),
                "a non-overspan range token thresholds at its low end, as for vanilla names");
    }
}
