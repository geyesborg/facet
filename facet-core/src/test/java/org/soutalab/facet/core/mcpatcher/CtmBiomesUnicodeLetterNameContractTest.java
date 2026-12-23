package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A {@code biomes=} name is registry-style {@code [A-Za-z0-9_.-]} with an
 * optional namespace. {@code Character.isLetterOrDigit} also reads Unicode
 * letters and digits, so an accented, CJK or Arabic-Indic token passed as
 * a parseable biome instead of refusing the rule whole like other garbled
 * names; an inverted list then matched every biome.
 */
class CtmBiomesUnicodeLetterNameContractTest {

    private static String refusal(String biomes) {
        return CtmRule.facesBiomesRefusal(
                McPatcherProperties.parse("biomes=" + biomes + "\n"));
    }

    @Test
    void unicodeLetterOrDigitBiomeNamesRefuseTheRule() {
        for (String bad : new String[] {
                "plains\u00e9", "\u5e73\u539f", "minecraft:plains\u0665",
                "plains \u00e9t\u00e9", "!\u5e73\u539f", "!plains\u00e9"}) {
            String refusal = refusal(bad);
            assertNotNull(refusal, bad);
            assertTrue(refusal.contains("biomes="), bad);
        }
    }

    @Test
    void plainBiomeNamesUnchanged() {
        for (String good : new String[] {
                "plains", "minecraft:plains", "deep_dark", "snowy-taiga",
                "a.b", "plains desert", "!plains", "!minecraft:plains desert"}) {
            assertNull(refusal(good), good);
        }
        // Existing garbled neighbours still refuse.
        for (String bad : new String[] {
                ":plains", "minecraft:", "a:b:c", "plains!", "plains desert!"}) {
            assertNotNull(refusal(bad), bad);
        }
    }
}
