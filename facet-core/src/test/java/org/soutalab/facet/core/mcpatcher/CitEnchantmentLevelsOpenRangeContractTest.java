package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code enchantmentLevels=5-} is the documented CIT spelling for "level 5 or
 * higher". It must install with threshold 5, and one token must stay one
 * threshold so a range cannot shift the next enchantment's level. Every case
 * runs the production parser, scanner or matcher.
 */
class CitEnchantmentLevelsOpenRangeContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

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
    void openEndedLevelInstallsAndMeansThatLevelOrHigher() throws IOException {
        String text = ARMOR + "enchantmentIDs=0\nenchantmentLevels=5-\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = scanOne(text);
        assertEquals(List.of(5), rule.enchantmentLevels());
        assertFalse(CitMatcher.matches(rule, chest(Map.of())), "unenchanted must not match");
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 4))), "level 4 is below 5-");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 5))), "level 5 matches 5-");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 9))), "level 9 matches 5-");
    }

    @Test
    void rangeTokenKeepsTheNextThresholdInPlace() throws IOException {
        String text = ARMOR + "enchantmentIDs=0 1\nenchantmentLevels=2-3 4\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = scanOne(text);
        assertEquals(List.of(2, 4), rule.enchantmentLevels());
        assertFalse(CitMatcher.matches(rule, chest(Map.of(0, 2, 1, 3))),
                "second enchantment needs level 4, not the range tail 3");
        assertTrue(CitMatcher.matches(rule, chest(Map.of(0, 2, 1, 4))));

        CitRule openSecond = scanOne(ARMOR + "enchantmentIDs=0 1\nenchantmentLevels=2 5-\n");
        assertEquals(List.of(2, 5), openSecond.enchantmentLevels());
        assertFalse(CitMatcher.matches(openSecond, chest(Map.of(0, 2, 1, 4))));
        assertTrue(CitMatcher.matches(openSecond, chest(Map.of(0, 2, 1, 5))));
    }

    @Test
    void garbledLevelTokensAreStillRefused() {
        for (String levels : List.of("abc", "3-x", "-", "2..3")) {
            String reason = CitRule.refusal(props(ARMOR + "enchantmentIDs=0\nenchantmentLevels="
                    + levels + "\n"));
            assertNotNull(reason, "must be refused: " + levels);
            assertTrue(reason.contains("enchantmentLevels"), reason);
        }
    }
}
