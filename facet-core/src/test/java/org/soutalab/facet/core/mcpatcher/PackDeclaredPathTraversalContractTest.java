package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Contracts for refusing {@code ..} traversal in pack-declared texture
 * paths: a {@code <channel>.palette} value in {@code color.properties} and
 * a CTM {@code tiles=} named/path token are both concatenated onto a
 * pack-relative base verbatim — {@code ../x.png} would read a different
 * file than declared, and enough {@code ..} segments escape the pack
 * directory entirely on directory packs. Refusal mirrors the sky/CIT seat
 * ({@link SkyLayer#resolveSource}): a refused palette is dropped and
 * reported through {@link CustomColors#unsupportedKeys()}, and a refused
 * tile collapses to a never-matching skip slot like {@code <skip>} and the
 * capped range expansion do.
 */
class PackDeclaredPathTraversalContractTest {

    private static McPatcherPackIndex scanIndex(Map<String, byte[]> pack) throws IOException {
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
    }

    @Test
    void declaredPaletteTraversalIsRefusedAndReported() throws IOException {
        // "sub\\..\\escape.png" in the file unescapes to sub\..\escape.png:
        // a backslash-separated .. still traverses on Windows, so it is
        // refused the same as the slash spelling.
        McPatcherPackIndex index = scanIndex(Map.of(
                "assets/minecraft/mcpatcher/color.properties",
                ("grass=112233\n"
                        + "grass.palette=../escape.png\n"
                        + "foliage.palette=sub\\\\..\\\\escape.png\n"
                        + "water.palette=colormap/water.png\n")
                        .getBytes(StandardCharsets.UTF_8)));
        CustomColors colors = index.customColors();
        assertNull(colors.palettePath(CustomColors.Channel.GRASS));
        assertNull(colors.palettePath(CustomColors.Channel.FOLIAGE));
        assertEquals("colormap/water.png", colors.palettePath(CustomColors.Channel.WATER));
        assertTrue(colors.unsupportedKeys().contains("grass.palette"));
        assertTrue(colors.unsupportedKeys().contains("foliage.palette"));
        assertFalse(colors.unsupportedKeys().contains("water.palette"));
    }

    @Test
    void paletteTraversalSpellingsAllRefused() {
        for (String bad : new String[]{"../x.png", "a/../x.png", "..", "x/../..", "a\\..\\x.png"}) {
            CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                    "grass.palette=" + bad.replace("\\", "\\\\") + "\n"));
            assertNull(colors.palettePath(CustomColors.Channel.GRASS), bad);
            assertTrue(colors.unsupportedKeys().contains("grass.palette"), bad);
        }
        for (String good : new String[]{"x.png", "a/b.png", "./x.png"}) {
            CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                    "grass.palette=" + good + "\n"));
            assertEquals(good, colors.palettePath(CustomColors.Channel.GRASS), good);
        }
    }

    @Test
    void ctmNamedTilesWithTraversalSkipTheirSlot() throws IOException {
        McPatcherPackIndex index = scanIndex(Map.of(
                "assets/minecraft/mcpatcher/ctm/glass.properties",
                ("method=random\n"
                        + "tiles=../evil.png sub\\\\..\\\\evil.png plain\n"
                        + "matchBlocks=stone\n").getBytes(StandardCharsets.UTF_8)));
        assertEquals(1, index.ctmRules().size());
        var tiles = index.ctmRules().get(0).tiles();
        assertEquals(3, tiles.size());
        assertEquals(TileRef.Kind.SKIP, tiles.get(0).kind(), "../evil.png");
        assertEquals(TileRef.Kind.SKIP, tiles.get(1).kind(), "sub\\..\\evil.png");
        assertEquals(TileRef.Kind.SPRITE, tiles.get(2).kind());
        assertEquals("assets/minecraft/mcpatcher/ctm/plain.png", tiles.get(2).path());
    }
}
