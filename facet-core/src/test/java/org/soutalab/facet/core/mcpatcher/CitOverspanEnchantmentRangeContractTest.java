package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A closed enchantment range wider than the expansion cap
 * ({@code enchantmentIDs=0-100000}) is a valid documented form whose
 * expansion cannot be materialized. It installs as an interval and
 * matches by membership instead of being refused whole or collapsing
 * to an empty list that would match unenchanted stacks. Narrow ranges
 * keep expanding exactly as before. Every case runs the production
 * parser, scanner or matcher.
 */
class CitOverspanEnchantmentRangeContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static CitItemView chest(Map<Integer, Integer> enchantments) {
        return new CitItemView("minecraft:diamond_chestplate", 0, 400, 1, enchantments, Map.of());
    }

    private static CitRule scanOne(String text) throws IOException {
        McPatcherPackScanner.Result result = McPatcherPackScanner.scan(PackResourceSource.ofMap(
                Map.of("assets/minecraft/optifine/cit/rule.properties",
                        text.getBytes(StandardCharsets.UTF_8))));
        assertEquals(1, result.index().citRules().size(), "rule installs: " + result.refusals());
        return result.index().citRules().get(0);
    }

    @Test
    void overspanIdRangeInstallsAsIntervalAndMatchesByMembership() throws IOException {
        String text = ARMOR + "enchantmentIDs=10-100000\n";
        assertNull(CitRule.refusal(McPatcherProperties.parse(text)));
        CitRule rule = scanOne(text);
        assertEquals(List.of(), rule.enchantmentIds());
        assertEquals(List.of(new CitRule.IntRange(10, 100000)), rule.enchantmentIdRanges());
        assertFalse(CitMatcher.matches(rule, chest(Map.of())), "unenchanted must not match");
        assertFalse(CitMatcher.matches(rule, chest(Map.of(9, 1))), "id 9 is below the interval");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(10, 1))), "id 10 is the interval start");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(100000, 1))), "interval end matches");
        assertFalse(CitMatcher.matches(rule, chest(Map.of(100001, 1))), "past the interval");
    }

    @Test
    void overspanLevelRangeBoundsTheMatchedEnchantmentLevel() throws IOException {
        CitRule rule = scanOne(ARMOR + "enchantmentIDs=0\nenchantmentLevels=1-70000\n");
        assertEquals(List.of(new CitRule.IntRange(1, 70000)), rule.enchantmentLevelRanges());
        assertFalse(CitMatcher.matches(rule, chest(Map.of())), "unenchanted must not match");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 1))));
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 70000))));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 70001))), "level past the interval");
    }

    @Test
    void overspanIdAndLevelRangesCombineAndReversedRangesNormalize() throws IOException {
        CitRule rule = scanOne(ARMOR + "enchantmentIDs=100000-10\nenchantmentLevels=70000-5\n");
        assertEquals(List.of(new CitRule.IntRange(10, 100000)), rule.enchantmentIdRanges());
        assertEquals(List.of(new CitRule.IntRange(5, 70000)), rule.enchantmentLevelRanges());
        assertFalse(CitMatcher.matches(rule, chest(Map.of(16, 4))), "level below the interval");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(16, 5))));
        assertFalse(CitMatcher.matches(rule, chest(Map.of(9, 5))), "id below the interval");
    }

    @Test
    void narrowRangesStillExpandAndPositionalLevelsAreUnchanged() throws IOException {
        CitRule rule = scanOne(ARMOR + "enchantmentIDs=0 16\nenchantmentLevels=1-3\n");
        assertEquals(List.of(0, 16), rule.enchantmentIds());
        assertEquals(List.of(1, 2, 3), rule.enchantmentLevels());
        assertEquals(List.of(), rule.enchantmentIdRanges());
        assertEquals(List.of(), rule.enchantmentLevelRanges());
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 1))), "id 16 is still required");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 1, 16, 2))));
    }
}
