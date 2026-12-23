package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Fixed-name channel colormap stem spelling: the stem is recognised
 * ASCII-case-insensitively, like the assets/root/kind folders.
 * {@code regionMatches(ignoreCase)} also folds Unicode case, so a
 * long-s {@code gra\u017f\u017f.png} or dotless-i
 * {@code fol\u0131age.png} installed as the grass/foliage palette and
 * stayed out of the unsupported list, instead of staying dead like
 * any other mistyped stem.
 */
class ChannelColormapUnicodeStemContractTest {

    private static McPatcherPackScanner.Result scan(String... paths) throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        for (String path : paths) {
            pack.put(path, "".getBytes(StandardCharsets.UTF_8));
        }
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void unicodeStemsInstallNothingAndWarn() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/optifine/colormap/gra\u017f\u017f.png",
                "assets/minecraft/optifine/colormap/fol\u0131age.png");

        assertNull(r.index().customColors(),
                "a Unicode-fold stem is no channel stem, so it installs nothing");
        assertEquals(1, r.unsupported().size(), () -> "unexpected: " + r.unsupported());
        assertTrue(r.unsupported().get(0).contains("unreferenced colormap"),
                () -> "unexpected: " + r.unsupported());
    }

    @Test
    void unicodeStemDoesNotShadowPlainStem() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/optifine/colormap/gra\u017f\u017f.png",
                "assets/minecraft/optifine/colormap/grass.png");

        assertEquals("assets/minecraft/optifine/colormap/grass.png",
                r.index().customColors().fixedNamePalettePath(CustomColors.Channel.GRASS));
    }

    @Test
    void asciiStemsStillConsumed() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/optifine/colormap/GRASS.png",
                "assets/minecraft/mcpatcher/colormap/Foliage.PNG",
                "assets/minecraft/optifine/colormap/water.png");

        CustomColors colors = r.index().customColors();
        assertNotNull(colors);
        assertEquals("assets/minecraft/optifine/colormap/GRASS.png",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertEquals("assets/minecraft/mcpatcher/colormap/Foliage.PNG",
                colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE));
        assertEquals("assets/minecraft/optifine/colormap/water.png",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void typoStemStaysDeadAndWarns() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/optifine/colormap/grasx.png");

        assertNull(r.index().customColors());
        assertEquals(1, r.unsupported().size(), () -> "unexpected: " + r.unsupported());
    }
}
