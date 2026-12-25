package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code CitRule.asciiLower(String)} lowers every {@code texture.<name>}
 * key and every enchantment/item token a CIT rule carries, and those
 * names are already lowercase in the common case. The old body built a
 * {@code StringBuilder} and a fresh {@code String} for every call
 * regardless. It now scans first and hands the input back unchanged
 * when no ASCII uppercase is present; the folded result is
 * character-identical when uppercase is present, and non-ASCII (the
 * Kelvin sign included) still never folds.
 */
class CitRuleAsciiLowerNoAllocContractTest {

    @Test
    void alreadyLowercaseNamesComeBackUnchanged() {
        String layer = new String("diamond_layer_1");
        assertSame(layer, CitRule.asciiLower(layer));
        String token = new String("minecraft:knockback");
        assertSame(token, CitRule.asciiLower(token));
        String empty = new String("");
        assertSame(empty, CitRule.asciiLower(empty));
        String punct = new String("311:5-._/ props");
        assertSame(punct, CitRule.asciiLower(punct));
    }

    @Test
    void nonAsciiNeverFoldsAndAllocatesNothing() {
        // The Kelvin sign folds to k under String.toLowerCase; here it
        // must stay a differing character, and with no ASCII uppercase
        // present the input comes back as-is.
        String kelvin = new String("knoc\u212aback");
        assertSame(kelvin, CitRule.asciiLower(kelvin));
        String umlaut = new String("\u00c4rmor");
        assertSame(umlaut, CitRule.asciiLower(umlaut));
    }

    @Test
    void asciiUppercaseStillFoldsExactly() {
        assertEquals("diamond_layer_1", CitRule.asciiLower("Diamond_Layer_1"));
        assertEquals("abc", CitRule.asciiLower("ABC"));
        assertEquals("abcz", CitRule.asciiLower("aBcZ"));
        assertEquals("z", CitRule.asciiLower("Z"));
        // Only the ASCII K folds; the Kelvin sign beside it does not.
        assertEquals("k\u212a", CitRule.asciiLower("K\u212a"));
        assertEquals("\u00e4rmor", CitRule.asciiLower("\u00e4RMOR"));
    }

    @Test
    void layerSheetKeysParseAsBefore() {
        CitRule lower = CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=minecraft:diamond_chestplate\n"
                        + "texture.diamond_layer_1=custom_top\n"),
                "lower.properties");
        assertEquals(Map.of("diamond_layer_1", "custom_top"), lower.layerTextures());
        CitRule upper = CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=minecraft:diamond_chestplate\n"
                        + "texture.Diamond_Layer_1=custom_top\n"),
                "upper.properties");
        assertEquals(Map.of("diamond_layer_1", "custom_top"), upper.layerTextures());
    }
}
