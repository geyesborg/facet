package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The dotted channel key forms are built once per channel instead
 * of being rebuilt as fresh strings for every property key the
 * parse and unsupported-key scans check. The spellings are exactly
 * the concatenations they replace, so every ruling is unchanged:
 * bare, palette and per-biome keys land in any ASCII case, the
 * exact lowercase per-biome spelling still wins, and unknown or
 * palette-lookalike keys stay unsupported.
 */
class CustomColorsChannelKeyFormsContractTest {

    @Test
    void dottedFormsAreTheChannelSpellings() {
        assertEquals("grass.", CustomColors.Channel.GRASS.prefix);
        assertEquals("grass.palette", CustomColors.Channel.GRASS.paletteKey);
        assertEquals("foliage.", CustomColors.Channel.FOLIAGE.prefix);
        assertEquals("foliage.palette", CustomColors.Channel.FOLIAGE.paletteKey);
        assertEquals("water.", CustomColors.Channel.WATER.prefix);
        assertEquals("water.palette", CustomColors.Channel.WATER.paletteKey);
        // One shared instance per channel, not a rebuild per ask.
        assertSame(CustomColors.Channel.GRASS.prefix,
                CustomColors.Channel.GRASS.prefix);
        assertSame(CustomColors.Channel.WATER.paletteKey,
                CustomColors.Channel.WATER.paletteKey);
    }

    @Test
    void channelKeysParseAndAreHonouredAsBefore() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grass=112233\n"
                        + "Grass.Palette=colormap/grass.png\n"
                        + "WATER.PLAINS=445566\n"
                        + "water.plains=778899\n"
                        + "foliage.forest=99aabb\n"
                        + "map.grass=010203\n"
                        + "dye.red=040506\n"));
        assertEquals("colormap/grass.png",
                colors.palettePath(CustomColors.Channel.GRASS));
        // Exact lowercase per-biome spelling wins over the variant.
        assertEquals(0x778899, colors.resolve(
                CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0xABCDEF));
        assertEquals(0x99aabb, colors.resolve(
                CustomColors.Channel.FOLIAGE, "forest", 0.5, 0.5, 0xABCDEF));
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void lookalikeAndUnknownKeysStayUnsupported() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "grassx.plains=112233\n"
                        + "grass.=445566\n"
                        + "particle.portal=778899\n"));
        assertEquals(List.of("grassx.plains", "grass.", "particle.portal"),
                colors.unsupportedKeys());
    }
}
