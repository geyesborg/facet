package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 235 (#1822): {@code Channel.values()} clones its array on
 * every call, and {@code CustomColors} asked seven times over — five
 * table lengths per instance, the {@code parse()} loop, and
 * {@code isHonoured()} once per property key. The cached array is
 * private, never returned and never written; these tests pin that
 * every channel still parses, resolves and is recognised as honoured
 * exactly as before, and that instances stay independent of each
 * other despite sharing the one cached array.
 */
class CustomColorsChannelValuesCacheContractTest {

    @Test
    void everyChannelParsesItsFixedPaletteAndBiomeForms() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=111111\ngrass.palette=colormap/g.png\ngrass.plains=aaaaaa\n"
                        + "foliage=222222\nfoliage.palette=colormap/f.png\n"
                        + "foliage.desert=bbbbbb\n"
                        + "water=333333\nwater.palette=colormap/w.png\n"
                        + "water.ocean=cccccc\n"));

        assertEquals(0x111111,
                colors.resolve(CustomColors.Channel.GRASS, "tundra", 0.5, 0.5, 0x999999));
        assertEquals(0x222222,
                colors.resolve(CustomColors.Channel.FOLIAGE, "tundra", 0.5, 0.5, 0x999999));
        assertEquals(0x333333,
                colors.resolve(CustomColors.Channel.WATER, "tundra", 0.5, 0.5, 0x999999));
        assertEquals(0xaaaaaa,
                colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        assertEquals(0xbbbbbb,
                colors.resolve(CustomColors.Channel.FOLIAGE, "desert", 0.5, 0.5, 0x999999));
        assertEquals(0xcccccc,
                colors.resolve(CustomColors.Channel.WATER, "ocean", 0.5, 0.5, 0x999999));
        assertEquals("colormap/g.png", colors.palettePath(CustomColors.Channel.GRASS));
        assertEquals("colormap/f.png", colors.palettePath(CustomColors.Channel.FOLIAGE));
        assertEquals("colormap/w.png", colors.palettePath(CustomColors.Channel.WATER));
        assertEquals(List.of(), colors.unsupportedKeys(),
                "every channel form is honoured, none recorded unsupported");
        assertFalse(colors.isEmpty());
    }

    @Test
    void honouredScanStillReachesEveryChannel() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "GRASS=111111\nFoliage.Palette=colormap/f.png\nWATER.OCEAN=cccccc\n"
                        + "particle.water=111111\ngrassx=111111\n"));

        assertEquals(List.of("particle.water", "grassx"), colors.unsupportedKeys(),
                "channel keys in any case stay honoured; lookalikes stay unsupported");
    }

    @Test
    void instancesStayIndependentAndEnumOrderIsUnchanged() {
        CustomColors first = CustomColors.parse(McPatcherProperties.parse("grass=111111\n"));
        CustomColors second = CustomColors.parse(McPatcherProperties.parse(""));

        first.installPalette(CustomColors.Channel.GRASS,
                new Colormap(new int[] {0xff444444}, 1, 1));
        first.installFixedNamePalettes(Map.of(
                CustomColors.Channel.WATER, "colormap/water.png"));

        assertEquals(0x444444,
                first.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        assertEquals(0x999999,
                second.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999),
                "installing on one instance does not leak into another");
        assertNull(second.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertTrue(second.isEmpty());
        assertArrayEquals(
                new CustomColors.Channel[] {
                    CustomColors.Channel.GRASS,
                    CustomColors.Channel.FOLIAGE,
                    CustomColors.Channel.WATER},
                CustomColors.Channel.values(),
                "channel order and ordinals are unchanged");
    }

    @Test
    void repeatedParsesKeepResolvingTheSame() {
        for (int i = 0; i < 50; i++) {
            CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                    "water=000001\nfoliage.plains=000002\n"));
            assertEquals(0x000001,
                    colors.resolve(CustomColors.Channel.WATER, "ocean", 0.5, 0.5, 0x999999));
            assertEquals(0x000002,
                    colors.resolve(CustomColors.Channel.FOLIAGE, "plains", 0.5, 0.5, 0x999999));
            assertEquals(0x999999,
                    colors.resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        }
    }
}
