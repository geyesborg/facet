package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Custom Colors known keys are fixed ASCII words recognised in any
 * ASCII case; a Unicode case-fold spelling (long-s, dotless-i) is a
 * mistyped key and stays unsupported, instead of landing as the
 * known key through equalsIgnoreCase/regionMatches(ignoreCase).
 */
class CustomColorsUnicodeCaseFoldContractTest {

    @Test
    void unicodeFoldKeysStayUnsupported() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "gra\u017fs=112233\n"
                        + "\u017fky=112233\n"
                        + "l\u0131lypad=112233\n"
                        + "fol\u0131age.palette=colormap/foliage.png\n"
                        + "gra\u017fs.plains=445566\n"));
        assertEquals(0xABCDEF, colors.resolve(
                CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0xABCDEF));
        assertNull(colors.sky());
        assertNull(colors.lilypad());
        assertNull(colors.palettePath(CustomColors.Channel.FOLIAGE));
        assertEquals(List.of("gra\u017fs", "\u017fky", "l\u0131lypad",
                "fol\u0131age.palette", "gra\u017fs.plains"),
                colors.unsupportedKeys());
    }

    @Test
    void asciiKeysInAnyCaseStillParse() {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "GRASS=112233\n"
                        + "Sky=223344\n"
                        + "LILYPAD=778899\n"
                        + "Foliage.Palette=colormap/foliage.png\n"
                        + "WATER.PLAINS=445566\n"));
        assertEquals(0x112233, colors.resolve(
                CustomColors.Channel.GRASS, "desert", 0.5, 0.5, 0xABCDEF));
        assertEquals(0x223344, colors.sky());
        assertEquals(0x778899, colors.lilypad());
        assertEquals("colormap/foliage.png",
                colors.palettePath(CustomColors.Channel.FOLIAGE));
        assertEquals(0x445566, colors.resolve(
                CustomColors.Channel.WATER, "plains", 0.5, 0.5, 0xABCDEF));
        // sky/fog parse but have no consumer yet, so Sky stays recorded.
        assertEquals(List.of("Sky"), colors.unsupportedKeys());
    }
}
