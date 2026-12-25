package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code CustomColors.asciiLowerCase(String)} lowers the biome name
 * {@code resolve} looks up — per grass/foliage/water block on the
 * IBlockColor path — and the per-biome key segment at pack load.
 * Registry biome names are already lowercase in the common case, but
 * the old body built a {@code StringBuilder} and a fresh
 * {@code String} for every call regardless. It now scans first and
 * hands the input back unchanged when no ASCII uppercase is present;
 * the folded result is character-identical when uppercase is
 * present, and non-ASCII (the Kelvin sign included) still never
 * folds.
 */
class CustomColorsAsciiLowerNoAllocContractTest {

    @Test
    void alreadyLowercaseBiomeNamesComeBackUnchanged() {
        String bare = new String("dark_forest");
        assertSame(bare, CustomColors.asciiLowerCase(bare));
        String namespaced = new String("minecraft:plains");
        assertSame(namespaced, CustomColors.asciiLowerCase(namespaced));
        String empty = new String("");
        assertSame(empty, CustomColors.asciiLowerCase(empty));
        String punct = new String("a-b_c.d/e 1");
        assertSame(punct, CustomColors.asciiLowerCase(punct));
    }

    @Test
    void nonAsciiNeverFoldsAndAllocatesNothing() {
        // The Kelvin sign folds to k under String.toLowerCase; here it
        // must stay a differing character, and with no ASCII uppercase
        // present the input comes back as-is.
        String kelvin = new String("dar\u212a_forest");
        assertSame(kelvin, CustomColors.asciiLowerCase(kelvin));
        String umlaut = new String("\u00c4rmor");
        assertSame(umlaut, CustomColors.asciiLowerCase(umlaut));
    }

    @Test
    void asciiUppercaseStillFoldsExactly() {
        assertEquals("dark_forest", CustomColors.asciiLowerCase("Dark_Forest"));
        assertEquals("minecraft:plains",
                CustomColors.asciiLowerCase("Minecraft:PLAINS"));
        assertEquals("abcz", CustomColors.asciiLowerCase("aBcZ"));
        assertEquals("z", CustomColors.asciiLowerCase("Z"));
        // Only the ASCII K folds; the Kelvin sign beside it does not.
        assertEquals("k\u212a", CustomColors.asciiLowerCase("K\u212a"));
        assertEquals("\u00e4rmor", CustomColors.asciiLowerCase("\u00e4RMOR"));
    }

    @Test
    void perBiomeColoursResolveAsBefore() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=112233\ngrass.plains=445566\ngrass.DARK_FOREST=778899\n"));
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.GRASS, "minecraft:plains", 0.5, 0.5, 0x999999));
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.GRASS, "PLAINS", 0.5, 0.5, 0x999999));
        assertEquals(0x778899,
                colors.resolve(CustomColors.Channel.GRASS, "minecraft:dark_forest", 0.5, 0.5, 0x999999));
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0x999999));
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, null, 0.5, 0.5, 0x999999));
    }
}
