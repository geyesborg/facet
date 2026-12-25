package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Perf seat 131 under #1822: both {@code hasTraversalSegment} copies
 * ({@link TileRef} for {@code tiles=} slots, {@link CustomColors} for
 * declared palette paths) scan segments in place instead of
 * {@code replace('\\', '/').split("/")} on every pack-declared path
 * checked at load. Behaviour-identical pin beyond
 * {@link PackDeclaredPathTraversalContractTest}: only a segment that
 * is exactly {@code ..} between {@code /} or {@code \} separators (or
 * the ends) traverses — {@code ...}, {@code ..a}, {@code a..} and
 * empty segments from doubled/trailing separators are ordinary
 * names, and a trailing or doubled-separator {@code ..} still
 * refuses.
 */
class TraversalSegmentScanContractTest {

    private static final String[] TRAVERSING = {
            "..", "../x.png", "a/../x.png", "a/..", "a//../x.png",
            "..\\x.png", "a\\..\\x.png", "a\\..", "a/..\\x.png", "a\\../x.png",
    };

    private static final String[] ORDINARY = {
            "x.png", "a/b.png", "./x.png", ".../x.png", "..a/x.png",
            "a../x.png", "a/.../x.png", "a//b.png", "a/b/", ".hidden/x.png",
            "..hidden", "a/..hidden/x.png",
    };

    @Test
    void palettePathsRefuseOnlyExactDotDotSegments() {
        for (String bad : TRAVERSING) {
            CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                    "grass.palette=" + bad.replace("\\", "\\\\") + "\n"));
            assertNull(colors.palettePath(CustomColors.Channel.GRASS), bad);
        }
        for (String good : ORDINARY) {
            CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                    "grass.palette=" + good.replace("\\", "\\\\") + "\n"));
            assertEquals(good, colors.palettePath(CustomColors.Channel.GRASS), good);
        }
    }

    @Test
    void tileSlotsSkipOnlyExactDotDotSegments() {
        for (String bad : TRAVERSING) {
            // A bare ".." tile token is a named tile: resolveName
            // appends .png, so the checked segment is "...png".
            if (bad.equals("..")) {
                continue;
            }
            List<TileRef> tiles = TileRef.expand(List.of(bad),
                    "assets/minecraft/optifine/ctm/glass", "assets/minecraft");
            assertEquals(1, tiles.size(), bad);
            assertEquals(TileRef.Kind.SKIP, tiles.get(0).kind(), bad);
        }
        for (String good : ORDINARY) {
            List<TileRef> tiles = TileRef.expand(List.of(good),
                    "assets/minecraft/optifine/ctm/glass", "assets/minecraft");
            assertEquals(1, tiles.size(), good);
            assertEquals(TileRef.Kind.SPRITE, tiles.get(0).kind(), good);
        }
    }
}
