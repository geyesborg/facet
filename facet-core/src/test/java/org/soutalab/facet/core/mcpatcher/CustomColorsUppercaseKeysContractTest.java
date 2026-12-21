package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Custom Colors known keys in any case: {@code GRASS=},
 * {@code Grass.Palette=}, {@code WATER.PLAINS=}, {@code LILYPAD=} and
 * {@code Palette.Format=} name the same keys their lowercase
 * spellings do (the {@code COLOR.properties} stem and folders around
 * this file already accept any case, and the palette.format value is
 * case-folded), instead of staying dead and recorded unsupported.
 * The exact lowercase spelling wins when both ship; garbled values
 * and unknown keys keep their handling.
 */
class CustomColorsUppercaseKeysContractTest {

    @Test
    void uppercaseKeysParseAndAreHonoured() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "GRASS=112233\n"
                        + "Grass.Palette=colormap/grass.png\n"
                        + "WATER.PLAINS=445566\n"
                        + "LILYPAD=778899\n"
                        + "Palette.Format=vanilla\n"));
        assertEquals(0x112233, colors.resolve(
                CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0xABCDEF));
        assertEquals("colormap/grass.png",
                colors.palettePath(CustomColors.Channel.GRASS));
        assertEquals(0x445566, colors.resolve(
                CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0xABCDEF));
        assertEquals(0x778899, colors.lilypad());
        assertEquals("vanilla", colors.paletteFormat());
        assertEquals(List.of(), colors.unsupportedKeys());
    }

    @Test
    void exactLowercaseSpellingWinsWhenBothShip() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "GRASS=112233\ngrass=445566\nLILYPAD=112233\nlilypad=445566\n"));
        assertEquals(0x445566, colors.resolve(
                CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0xABCDEF));
        assertEquals(0x445566, colors.lilypad());
    }

    @Test
    void garbledAndUnknownUppercaseKeysStayUnsupported() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "GRASS=not-a-colour\nPARTICLE.WATER=112233\n"));
        assertEquals(0xABCDEF, colors.resolve(
                CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0xABCDEF));
        assertNull(colors.lilypad());
        assertEquals(List.of("GRASS", "PARTICLE.WATER"), colors.unsupportedKeys());
    }
}
