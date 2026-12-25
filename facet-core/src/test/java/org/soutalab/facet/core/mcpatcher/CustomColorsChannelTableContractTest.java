package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 113 (#1822): the five Channel-keyed tables are
 * ordinal-indexed arrays instead of HashMaps, and the fixed colour
 * is an {@code int[]} slot with -1 for absent. A declared
 * {@code 000000} must still resolve as a colour (not the fallback),
 * resolution order stays per-biome, then palette, then fixed, then
 * fallback, fixed-name installs stay put-if-absent, and
 * {@code isEmpty()} keeps its exact meaning — including that an
 * installed palette alone does not make the pack non-empty.
 */
class CustomColorsChannelTableContractTest {

    @Test
    void declaredBlackAndWhiteResolveAndAbsentChannelFallsBack() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=000000\nwater=ffffff\n"));

        assertEquals(0x000000,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999),
                "declared 000000 is a colour, not absent");
        assertEquals(0xffffff,
                colors.resolve(CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0x999999));
        assertEquals(0x999999,
                colors.resolve(CustomColors.Channel.FOLIAGE, "plains", 0.5, 0.5, 0x999999),
                "undeclared channel keeps the vanilla fallback");
        assertFalse(colors.isEmpty());
    }

    @Test
    void resolutionOrderIsBiomeThenPaletteThenFixed() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=111111\ngrass.plains=222222\nfoliage=333333\n"));
        colors.installPalette(CustomColors.Channel.GRASS,
                new Colormap(new int[] {0xff444444}, 1, 1));
        colors.installPalette(CustomColors.Channel.FOLIAGE,
                new Colormap(new int[] {0xff555555}, 1, 1));

        assertEquals(0x222222,
                colors.resolve(CustomColors.Channel.GRASS, "minecraft:plains", 0.5, 0.5, 0x999999),
                "per-biome fixed wins over palette and fixed");
        assertEquals(0x444444,
                colors.resolve(CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0x999999),
                "palette wins over fixed where no biome colour matches");
        assertEquals(0x555555,
                colors.resolve(CustomColors.Channel.FOLIAGE, null, 0.5, 0.5, 0x999999),
                "palette answers with no biome name");
    }

    @Test
    void palettePathsAndFixedNameInstallStayPutIfAbsent() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass.palette=colormap/custom-grass.png\n"));

        assertEquals("colormap/custom-grass.png",
                colors.palettePath(CustomColors.Channel.GRASS));
        assertNull(colors.palettePath(CustomColors.Channel.WATER));
        assertNull(colors.fixedNamePalettePath(CustomColors.Channel.GRASS));

        colors.installFixedNamePalettes(Map.of(
                CustomColors.Channel.GRASS, "colormap/grass.png",
                CustomColors.Channel.WATER, "colormap/water.png"));
        colors.installFixedNamePalettes(Map.of(
                CustomColors.Channel.GRASS, "colormap/other.png",
                CustomColors.Channel.FOLIAGE, "  "));

        assertEquals("colormap/grass.png",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS),
                "second fixed-name install does not overwrite the first");
        assertEquals("colormap/water.png",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertNull(colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE),
                "blank fixed-name path is not stored");
        assertFalse(colors.isEmpty());
    }

    @Test
    void isEmptyKeepsItsExactMeaning() {
        assertTrue(CustomColors.parse(McPatcherProperties.parse("")).isEmpty(),
                "nothing declared is empty");

        CustomColors paletteOnly = CustomColors.parse(McPatcherProperties.parse(""));
        paletteOnly.installPalette(CustomColors.Channel.GRASS,
                new Colormap(new int[] {0xff444444}, 1, 1));
        assertTrue(paletteOnly.isEmpty(),
                "an installed palette alone never counted toward isEmpty");

        assertFalse(CustomColors.parse(McPatcherProperties.parse(
                "grass.plains=112233\n")).isEmpty(), "per-biome colour counts");
        assertFalse(CustomColors.parse(McPatcherProperties.parse(
                "water.palette=colormap/w.png\n")).isEmpty(), "palette path counts");
        assertFalse(CustomColors.parse(McPatcherProperties.parse(
                "sky=112233\n")).isEmpty(), "sky counts");

        CustomColors fixedNameOnly = CustomColors.parse(McPatcherProperties.parse(""));
        fixedNameOnly.installFixedNamePalettes(Map.of(
                CustomColors.Channel.WATER, "colormap/water.png"));
        assertFalse(fixedNameOnly.isEmpty(), "fixed-name path counts");
    }
}
