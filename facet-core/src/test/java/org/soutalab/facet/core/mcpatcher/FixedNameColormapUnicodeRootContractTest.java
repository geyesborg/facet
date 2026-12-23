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
 * Fixed-name colormap root spelling: the root segment is recognised
 * ASCII-case-insensitively, like {@code canonicalRoot} for rule files.
 * {@code equalsIgnoreCase} also folds Unicode case, so a dotless-i
 * {@code opt\u0131fine/} root installed its fixed-name palettes while
 * every rule file under that root stayed dead.
 */
class FixedNameColormapUnicodeRootContractTest {

    private static McPatcherPackScanner.Result scan(String... paths) throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        for (String path : paths) {
            pack.put(path, "".getBytes(StandardCharsets.UTF_8));
        }
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void dotlessIRootFixedNameStaysDead() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/opt\u0131fine/colormap/water.png",
                "assets/minecraft/opt\u0131fine/colormap/grass.png");

        assertNull(r.index().customColors(),
                "a dotless-i root is no root, so its palettes install nothing");
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void dotlessIRootDoesNotShadowPlainRoot() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/opt\u0131fine/colormap/water.png",
                "assets/minecraft/optifine/colormap/water.png");

        assertEquals("assets/minecraft/optifine/colormap/water.png",
                r.index().customColors().fixedNamePalettePath(CustomColors.Channel.WATER));
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void asciiRootsAndColormapFolderStillConsumed() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/OPTIFINE/COLORMAP/water.png",
                "assets/minecraft/McPatcher/Colormap/grass.png",
                "assets/minecraft/optifine/colormap/foliage.png");

        CustomColors colors = r.index().customColors();
        assertNotNull(colors);
        assertEquals("assets/minecraft/OPTIFINE/COLORMAP/water.png",
                colors.fixedNamePalettePath(CustomColors.Channel.WATER));
        assertEquals("assets/minecraft/McPatcher/Colormap/grass.png",
                colors.fixedNamePalettePath(CustomColors.Channel.GRASS));
        assertEquals("assets/minecraft/optifine/colormap/foliage.png",
                colors.fixedNamePalettePath(CustomColors.Channel.FOLIAGE));
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }

    @Test
    void typoRootStaysDead() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "assets/minecraft/optifinx/colormap/water.png");

        assertNull(r.index().customColors());
        assertTrue(r.unsupported().isEmpty(), () -> "unexpected: " + r.unsupported());
    }
}
