package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Custom Colors {@code palette.format=grid} consumer (#2742): the
 * palette is sampled by biome id (x, one column per biome, wrapping
 * by image width) and world height (y, world y=0 at the top of the
 * image, topping out at the image height), beside the climate path
 * so {@code resolve}/{@code colorAt} are unchanged. A biome with no
 * era id never climate-samples: the fixed colour answers when one
 * ships, the vanilla fallback otherwise.
 */
class CustomColorsGridContractTest {

    // 4 wide (biome ids 0..3, wrapping), 3 tall (world y 0..2,
    // topping out). Pixel value encodes its own coordinates:
    // 0x100000 + y * 0x100 + x, alpha set to prove it is dropped.
    private static Colormap gridMap() {
        int[] argb = new int[4 * 3];
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 4; x++) {
                argb[y * 4 + x] = 0xFF000000 | 0x100000 + y * 0x100 + x;
            }
        }
        return new Colormap(argb, 4, 3);
    }

    private static CustomColors gridColors(String extra) {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "palette.format=grid\n" + extra));
        colors.installPalette(CustomColors.Channel.GRASS, gridMap());
        return colors;
    }

    @Test
    void gridSamplesBiomeColumnAndHeightRow() {
        CustomColors colors = gridColors("");
        // Plains (id 1) at sea level tops out to the bottom row of a
        // 3-tall map; y=0 is the top row, y=1 the middle.
        assertEquals(0x100001, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1, 0, 0xABCDEF));
        assertEquals(0x100101, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1, 1, 0xABCDEF));
        assertEquals(0x100201, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1, 64, 0xABCDEF));
        assertEquals(0x100203, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:desert", 3, 255, 0xABCDEF));
    }

    @Test
    void gridWrapsBiomeIdByImageWidth() {
        CustomColors colors = gridColors("");
        // Rare variant = common + 128 wraps onto the common column
        // of a narrower map; any id past the width wraps the same way.
        assertEquals(0x100001, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1 + 128, 0, 0xABCDEF));
        assertEquals(0x100002, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:desert", 6, 0, 0xABCDEF));
    }

    @Test
    void gridClampsNegativeHeightToTopRow() {
        CustomColors colors = gridColors("");
        assertEquals(0x100001, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1, -5, 0xABCDEF));
    }

    @Test
    void perBiomeFixedColourWinsOverGridPalette() {
        CustomColors colors = gridColors("grass.plains=112233\n");
        assertEquals(0x112233, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1, 64, 0xABCDEF));
        assertEquals(0x100202, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:desert", 2, 64, 0xABCDEF));
    }

    @Test
    void noEraBiomeIdFallsBackInsteadOfClimateSampling() {
        CustomColors withFixed = gridColors("grass=445566\n");
        assertEquals(0x445566, withFixed.resolveGrid(
                CustomColors.Channel.GRASS, "example:modded", -1, 64, 0xABCDEF));
        CustomColors noFixed = gridColors("");
        assertEquals(0xABCDEF, noFixed.resolveGrid(
                CustomColors.Channel.GRASS, "example:modded", -1, 64, 0xABCDEF));
    }

    @Test
    void gridWithoutPaletteKeepsFixedThenVanilla() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "palette.format=grid\ngrass=445566\n"));
        assertEquals(0x445566, colors.resolveGrid(
                CustomColors.Channel.GRASS, "minecraft:plains", 1, 64, 0xABCDEF));
        assertEquals(0xABCDEF, colors.resolveGrid(
                CustomColors.Channel.FOLIAGE, "minecraft:plains", 1, 64, 0xABCDEF));
    }

    @Test
    void gridContentAndVanillaFallbackPredicates() {
        // Palette installed: the channel has grid content, and an
        // id-less biome with no fixed colour reaches vanilla.
        CustomColors paletteOnly = gridColors("");
        assertTrue(paletteOnly.hasGridContent(CustomColors.Channel.GRASS));
        assertFalse(paletteOnly.hasGridContent(CustomColors.Channel.FOLIAGE));
        assertTrue(paletteOnly.gridFallbackReachesVanilla(
                CustomColors.Channel.GRASS, "example:modded"));
        // A channel fixed colour answers instead of vanilla.
        CustomColors withFixed = gridColors("grass=445566\n");
        assertFalse(withFixed.gridFallbackReachesVanilla(
                CustomColors.Channel.GRASS, "example:modded"));
        // A per-biome fixed colour answers for its own biome only.
        CustomColors perBiome = gridColors("grass.modded=112233\n");
        assertFalse(perBiome.gridFallbackReachesVanilla(
                CustomColors.Channel.GRASS, "example:modded"));
        assertTrue(perBiome.gridFallbackReachesVanilla(
                CustomColors.Channel.GRASS, "example:other"));
        // No palette: nothing grid-specific is lost, fixed or not.
        CustomColors noPalette = CustomColors.parse(McPatcherProperties.parse(
                "palette.format=grid\nfoliage=112233\n"));
        assertTrue(noPalette.hasGridContent(CustomColors.Channel.FOLIAGE));
        assertFalse(noPalette.hasGridContent(CustomColors.Channel.GRASS));
        assertFalse(noPalette.gridFallbackReachesVanilla(
                CustomColors.Channel.FOLIAGE, "example:modded"));
    }

    @Test
    void vanillaFormatIsNotGrid() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "palette.format=vanilla\ngrass=445566\n"));
        assertFalse(colors.isGridFormat());
    }
}
