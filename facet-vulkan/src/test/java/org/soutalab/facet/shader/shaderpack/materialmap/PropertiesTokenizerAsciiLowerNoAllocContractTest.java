package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@code PropertiesTokenizer.asciiLower(String)} lowers every state
 * property key, value and bare alternate token in a pack's
 * block.properties. Registry state names and values are already
 * lowercase in the common case, but the old body built a
 * {@code StringBuilder} and a fresh {@code String} for every token
 * regardless. It now scans first and hands the input back unchanged
 * when no ASCII uppercase is present; the folded result is
 * character-identical when uppercase is present, and non-ASCII (the
 * Kelvin sign included) still never folds.
 */
class PropertiesTokenizerAsciiLowerNoAllocContractTest {

    @Test
    void alreadyLowercaseTokensComeBackUnchanged() {
        String key = new String("facing");
        assertSame(key, PropertiesTokenizer.asciiLower(key));
        String value = new String("dark_oak");
        assertSame(value, PropertiesTokenizer.asciiLower(value));
        String empty = new String("");
        assertSame(empty, PropertiesTokenizer.asciiLower(empty));
        String punct = new String("a-b_c.d/e 1");
        assertSame(punct, PropertiesTokenizer.asciiLower(punct));
    }

    @Test
    void nonAsciiNeverFoldsAndAllocatesNothing() {
        // The Kelvin sign folds to k under String.toLowerCase; here it
        // must stay a differing character, and with no ASCII uppercase
        // present the input comes back as-is.
        String kelvin = new String("dar\u212aoak");
        assertSame(kelvin, PropertiesTokenizer.asciiLower(kelvin));
        String umlaut = new String("\u00c4rmor");
        assertSame(umlaut, PropertiesTokenizer.asciiLower(umlaut));
    }

    @Test
    void asciiUppercaseStillFoldsExactly() {
        assertEquals("facing", PropertiesTokenizer.asciiLower("FACING"));
        assertEquals("dark_oak", PropertiesTokenizer.asciiLower("Dark_Oak"));
        assertEquals("abcz", PropertiesTokenizer.asciiLower("aBcZ"));
        assertEquals("z", PropertiesTokenizer.asciiLower("Z"));
        // Only the ASCII K folds; the Kelvin sign beside it does not.
        assertEquals("k\u212a", PropertiesTokenizer.asciiLower("K\u212a"));
        assertEquals("\u00e4rmor", PropertiesTokenizer.asciiLower("\u00e4RMOR"));
    }

    @Test
    void statePropertiesParseAsBefore() {
        assertEquals(Map.of("facing", "north,south"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,south").stateProperties());
        assertEquals(Map.of("facing", "north,south", "hinge", "right"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:FACING=NORTH,SOUTH:HINGE=RIGHT")
                        .stateProperties());
        assertEquals(Map.of("type", "dar\u212aoak"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:leaves:type=dar\u212aoak").stateProperties());
    }
}
