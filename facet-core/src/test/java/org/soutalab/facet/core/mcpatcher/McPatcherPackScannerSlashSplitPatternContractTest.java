package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code McPatcherPackScanner}'s eight path-segment sites split on the
 * one constant text {@code /} — six at limit 0 (fixed-name colormaps,
 * unsupported features, consumed colormaps, emissive config and its
 * twin check, layout parsing) and two keeping trailing empties
 * (canonical pack path, spelling rank). An earlier seat hoisted the
 * pattern compile into one shared {@code Pattern}, but each call
 * still ran that pattern's Matcher, list and regex engine over the
 * path. {@code splitSlash} / {@code splitSlashKeepTrailing} now scan
 * the segments in place in two passes; the split rulings are
 * unchanged, including the limit-0 trailing-empty drop the
 * segment-count checks rely on and the kept trailing empty the
 * canonical/rank checks see.
 */
class McPatcherPackScannerSlashSplitPatternContractTest {

    @Test
    void splitSlashRulingsUnchanged() {
        assertArrayEquals(new String[]{"assets", "minecraft", "optifine", "colormap", "water.png"},
                McPatcherPackScanner.splitSlash("assets/minecraft/optifine/colormap/water.png"));
        // Limit 0, as String.split("/") had: trailing empties dropped,
        // leading and inner empties kept.
        assertArrayEquals(new String[]{"a", "b"}, McPatcherPackScanner.splitSlash("a/b/"));
        assertArrayEquals(new String[]{"a", "b"}, McPatcherPackScanner.splitSlash("a/b//"));
        assertArrayEquals(new String[]{"", "a"}, McPatcherPackScanner.splitSlash("/a"));
        assertArrayEquals(new String[]{"a", "", "b"}, McPatcherPackScanner.splitSlash("a//b"));
        assertArrayEquals(new String[]{""}, McPatcherPackScanner.splitSlash(""));
        assertArrayEquals(new String[0], McPatcherPackScanner.splitSlash("/"));
        assertArrayEquals(new String[0], McPatcherPackScanner.splitSlash("///"));
        assertArrayEquals(new String[]{"", "", "a"}, McPatcherPackScanner.splitSlash("//a//"));
        assertArrayEquals(new String[]{"a\\b"}, McPatcherPackScanner.splitSlash("a\\b"));
    }

    @Test
    void splitSlashKeepTrailingRulingsUnchanged() {
        assertArrayEquals(new String[]{"assets", "minecraft", "optifine", "emissive.properties"},
                McPatcherPackScanner.splitSlashKeepTrailing(
                        "assets/minecraft/optifine/emissive.properties"));
        // Limit -1, as String.split("/", -1) had: trailing empties kept.
        assertArrayEquals(new String[]{"a", "b", ""},
                McPatcherPackScanner.splitSlashKeepTrailing("a/b/"));
        assertArrayEquals(new String[]{"a", "b", "", ""},
                McPatcherPackScanner.splitSlashKeepTrailing("a/b//"));
        assertArrayEquals(new String[]{"", "a"},
                McPatcherPackScanner.splitSlashKeepTrailing("/a"));
        assertArrayEquals(new String[]{"a", "", "b"},
                McPatcherPackScanner.splitSlashKeepTrailing("a//b"));
        assertArrayEquals(new String[]{""},
                McPatcherPackScanner.splitSlashKeepTrailing(""));
        assertArrayEquals(new String[]{"", ""},
                McPatcherPackScanner.splitSlashKeepTrailing("/"));
        assertArrayEquals(new String[]{"", "", "", ""},
                McPatcherPackScanner.splitSlashKeepTrailing("///"));
        assertArrayEquals(new String[]{"a\\b"},
                McPatcherPackScanner.splitSlashKeepTrailing("a\\b"));
    }

    @Test
    void fixedNameColormapsParseAsBefore() {
        // The trailing slash on the grass path is dropped by the
        // limit-0 split, so it still counts as the five-segment
        // fixed-name layout exactly as before.
        Map<CustomColors.Channel, String> out = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/optifine/colormap/water.png",
                "assets/minecraft/mcpatcher/colormap/grass.png/",
                "assets/minecraft/optifine/colormap/foliage.png",
                "assets/minecraft/optifine/colormap/notachannel.png",
                "readme.txt"));
        assertEquals(Map.of(
                CustomColors.Channel.WATER, "assets/minecraft/optifine/colormap/water.png",
                CustomColors.Channel.GRASS, "assets/minecraft/mcpatcher/colormap/grass.png/",
                CustomColors.Channel.FOLIAGE, "assets/minecraft/optifine/colormap/foliage.png"), out);
    }
}
