package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A per-biome colour key segment was copied out of the key with
 * {@code substring}, copied again by {@code asciiTrim} when padded,
 * and copied again (twice with a capital) when the namespace tail
 * was cut out and lowered; {@code resolve}'s lookup name likewise
 * substring-copied the tail before lowering it. The trim bounds and
 * first colon are now found in the key/name itself and the tail is
 * ASCII-lowered from those bounds in one copy. The normalised name
 * is character-identical for every spelling, and a bare lowercase
 * lookup name still comes back unchanged with no allocation.
 */
class CustomColorsBiomeBoundsContractTest {

    /** The old per-biome composition: substring, trim, cut, lower. */
    private static String oldPerBiomeName(String key, int start) {
        String segment = key.substring(start);
        int lo = 0;
        int hi = segment.length();
        while (lo < hi && isAsciiWhitespace(segment.charAt(lo))) {
            lo++;
        }
        while (hi > lo && isAsciiWhitespace(segment.charAt(hi - 1))) {
            hi--;
        }
        String trimmed = segment.substring(lo, hi);
        int colon = trimmed.indexOf(':');
        return CustomColors.asciiLowerCase(
                colon >= 0 ? trimmed.substring(colon + 1) : trimmed);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n'
                || c == 0x0b || c == '\f';
    }

    @Test
    void perBiomeNameMatchesTheOldComposition() {
        String[] keys = {
            "grass.plains", "grass.PLAINS", "grass.Dark_Forest",
            "grass.minecraft:plains", "grass.MINECRAFT:PLAINS",
            "grass. plains ", "grass.\tplains\t", "grass. minecraft:plains ",
            "grass.minecraft: plains", "grass.minecraft :plains",
            "grass.", "grass. ", "grass.minecraft:", "grass.:",
            "grass.a:b:c", "grass.A:B:C", "grass.dar\u212a_forest",
            "grass.MINECRAFT:dar\u212a_forest", "grass.\u0001plains",
            "grass.plains\u0001", "grass.\u2003plains", "grass.plains\u2003",
            "foliage. \u000b\fDark_Forest\r\n",
        };
        for (String key : keys) {
            int start = key.indexOf('.') + 1;
            assertEquals(oldPerBiomeName(key, start),
                    CustomColors.perBiomeName(key, start),
                    "per-biome name for <" + key + ">");
        }
        assertEquals("plains", CustomColors.perBiomeName("grass. MINECRAFT:PLAINS ", 6));
        assertEquals("", CustomColors.perBiomeName("grass.minecraft:", 6));
        assertEquals("", CustomColors.perBiomeName("grass.  ", 6));
    }

    @Test
    void lookupNameMatchesAndBareLowercaseAllocatesNothing() {
        String[] names = {
            "plains", "PLAINS", "minecraft:plains", "MINECRAFT:PLAINS",
            "a:b:c", ":plains", "minecraft:", ":", "",
            "dar\u212a_forest", "MINECRAFT:dar\u212a_forest",
        };
        for (String name : names) {
            int colon = name.indexOf(':');
            String old = CustomColors.asciiLowerCase(
                    colon >= 0 ? name.substring(colon + 1) : name);
            assertEquals(old, CustomColors.biomeLookupName(name),
                    "lookup key for <" + name + ">");
        }
        String bare = new String("dark_forest");
        assertSame(bare, CustomColors.biomeLookupName(bare));
        assertSame(bare, CustomColors.asciiLowerCase(bare, 0, bare.length()));
    }

    @Test
    void perBiomeColoursResolveAsBefore() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass.MINECRAFT\\:PLAINS=112233\n"
                        + "foliage.dark_forest=445566\n"
                        + "water.minecraft\\:=778899\n"));
        assertEquals(0x112233,
                colors.resolve(CustomColors.Channel.GRASS, "minecraft:plains", 0.5, 0.5, 0x999999));
        assertEquals(0x445566,
                colors.resolve(CustomColors.Channel.FOLIAGE, "MINECRAFT:Dark_Forest", 0.5, 0.5, 0x999999));
        assertEquals(0x999999,
                colors.resolve(CustomColors.Channel.WATER, "minecraft:plains", 0.5, 0.5, 0x999999));
        assertTrue(colors.unsupportedKeys().contains("water.minecraft:"),
                "empty biome segment stays unsupported: " + colors.unsupportedKeys());
    }
}
