package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Perf seat 133 (#1822): {@code fixedNameColormaps} used to re-split
 * every pack path inside its root x exactness-rank loops (2 roots x
 * 32 rank combinations, so 64 splits per path, most of them for paths
 * that are not colormaps at all). It now splits each path once, keeps
 * only the five-segment {@code assets/<ns>/<root>/colormap/<file>}
 * candidates, and runs the same rank loops over just those. The
 * ruling must stay the old one exactly: root order, the five
 * exactness ranks, ASCII-only folder folds, and the split's own
 * trailing-empty-segment behaviour.
 */
class FixedNameColormapCandidateScanContractTest {

    @Test
    void rankAndRootRulingUnchanged() {
        Map<CustomColors.Channel, String> out = McPatcherPackScanner.fixedNameColormaps(List.of(
                // Exact stem outranks exact extension within one root.
                "assets/minecraft/optifine/colormap/WATER.png",
                "assets/minecraft/optifine/colormap/water.PNG",
                // The mcpatcher root shadows optifine across spellings.
                "assets/minecraft/optifine/colormap/grass.png",
                "assets/example/MCPATCHER/COLORMAP/GRASS.PNG",
                // Canonical foliage wins over its uppercase twin.
                "assets/minecraft/optifine/colormap/FOLIAGE.PNG",
                "assets/minecraft/optifine/colormap/foliage.png",
                // Ordinary pack paths are not candidates.
                "assets/minecraft/textures/block/stone.png",
                "assets/minecraft/optifine/ctm/glass/glass.properties",
                "pack.mcmeta"));
        assertEquals(Map.of(
                CustomColors.Channel.WATER,
                "assets/minecraft/optifine/colormap/water.PNG",
                CustomColors.Channel.GRASS,
                "assets/example/MCPATCHER/COLORMAP/GRASS.PNG",
                CustomColors.Channel.FOLIAGE,
                "assets/minecraft/optifine/colormap/foliage.png"), out);
    }

    @Test
    void nearMissesStayDeadAndSplitEdgesKeepTheirRuling() {
        Map<CustomColors.Channel, String> out = McPatcherPackScanner.fixedNameColormaps(List.of(
                // Wrong segment counts, folder, root and stem.
                "assets/minecraft/optifine/colormap/nested/grass.png",
                "assets/minecraft/optifine/colormaps/grass.png",
                "assets/minecraft/shaders/colormap/grass.png",
                "assets/minecraft/optifine/colormap/grass.jpg",
                "assets/minecraft/optifine/colormap/grass2.png",
                // Unicode folds stay dead: dotless-i root, long-s assets.
                "assets/minecraft/opt\u0131fine/colormap/grass.png",
                "a\u017fsets/minecraft/optifine/colormap/grass.png"));
        assertTrue(out.isEmpty(), () -> "near misses installed: " + out);

        // The split drops trailing empty segments, so a trailing slash
        // still reads as the five-segment colormap path, and the
        // namespace segment itself is never checked by this seat.
        assertEquals(Map.of(CustomColors.Channel.GRASS,
                        "assets/minecraft/optifine/colormap/grass.png/"),
                McPatcherPackScanner.fixedNameColormaps(List.of(
                        "assets/minecraft/optifine/colormap/grass.png/")));
        assertEquals(Map.of(CustomColors.Channel.WATER,
                        "assets//optifine/colormap/water.png"),
                McPatcherPackScanner.fixedNameColormaps(List.of(
                        "assets//optifine/colormap/water.png")));
    }

    @Test
    void generatedPathSetsMatchTheOldSixtyFourSplitRuling() {
        String[] assets = {"assets", "ASSETS", "Assets", "a\u017fsets", "asset"};
        String[] namespaces = {"minecraft", "example", "", "MINECRAFT"};
        String[] roots = {"mcpatcher", "optifine", "MCPATCHER", "OptiFine",
                "opt\u0131fine", "shaders"};
        String[] folders = {"colormap", "COLORMAP", "Colormap", "ctm", "colormaps"};
        String[] files = {"grass.png", "GRASS.PNG", "Grass.Png", "foliage.png",
                "FOLIAGE.png", "water.PNG", "WATER.png", "redstone.png",
                "grass.jpg", "grass.png/", ".png"};
        String[] noise = {"pack.mcmeta", "assets/minecraft/textures/block/stone.png",
                "assets/minecraft/optifine/ctm/a.properties", "", "/", "a/b/c/d/e/f"};
        Random random = new Random(133_1822L);
        for (int trial = 0; trial < 400; trial++) {
            List<String> paths = new ArrayList<>();
            int count = random.nextInt(25);
            for (int i = 0; i < count; i++) {
                if (random.nextInt(4) == 0) {
                    paths.add(noise[random.nextInt(noise.length)]);
                } else {
                    paths.add(assets[random.nextInt(assets.length)] + "/"
                            + namespaces[random.nextInt(namespaces.length)] + "/"
                            + roots[random.nextInt(roots.length)] + "/"
                            + folders[random.nextInt(folders.length)] + "/"
                            + files[random.nextInt(files.length)]);
                }
            }
            assertEquals(oldRuling(paths),
                    McPatcherPackScanner.fixedNameColormaps(paths),
                    () -> "paths: " + paths);
        }
    }

    /** The pre-seat algorithm: split every path in every rank pass. */
    private static Map<CustomColors.Channel, String> oldRuling(List<String> paths) {
        List<String> sorted = new ArrayList<>(paths);
        sorted.sort(Comparator.naturalOrder());
        Map<CustomColors.Channel, String> out = new HashMap<>();
        for (String root : List.of("mcpatcher", "optifine")) {
            for (boolean exactAssets : List.of(true, false)) {
                for (boolean exactRoot : List.of(true, false)) {
                    for (boolean exactFolder : List.of(true, false)) {
                        for (boolean exactStem : List.of(true, false)) {
                            for (boolean exactPng : List.of(true, false)) {
                                for (String path : sorted) {
                                    String[] seg = path.split("/");
                                    if (seg.length != 5
                                            || !asciiEqualsIgnoreCase(seg[0], "assets")
                                            || seg[0].equals("assets") != exactAssets
                                            || !asciiEqualsIgnoreCase(seg[2], root)
                                            || seg[2].equals(root) != exactRoot
                                            || !asciiEqualsIgnoreCase(seg[3], "colormap")
                                            || seg[3].equals("colormap") != exactFolder
                                            || seg[4].endsWith(".png") != exactPng) {
                                        continue;
                                    }
                                    for (CustomColors.Channel channel
                                            : CustomColors.Channel.values()) {
                                        if (isChannelColormap(seg[4], channel)
                                                && seg[4].startsWith(channel.key + ".")
                                                        == exactStem) {
                                            out.putIfAbsent(channel, path);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    private static boolean isChannelColormap(String fileName,
            CustomColors.Channel channel) {
        return fileName.length() == channel.key.length() + 4
                && asciiEqualsIgnoreCase(
                        fileName.substring(0, channel.key.length()), channel.key)
                && fileName.charAt(channel.key.length()) == '.'
                && fileName.length() >= 4
                && fileName.regionMatches(true, fileName.length() - 4, ".png", 0, 4);
    }

    private static boolean asciiEqualsIgnoreCase(String segment, String known) {
        if (segment.length() != known.length()) {
            return false;
        }
        for (int i = 0; i < known.length(); i++) {
            char a = segment.charAt(i);
            char b = known.charAt(i);
            if (a >= 'A' && a <= 'Z') {
                a = (char) (a + ('a' - 'A'));
            }
            if (b >= 'A' && b <= 'Z') {
                b = (char) (b + ('a' - 'A'));
            }
            if (a != b) {
                return false;
            }
        }
        return true;
    }
}
