package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A Windows-authored pack may ship {@code COLORMAP/} as the fixed-name
 * colormap folder: the folder name is recognised case-insensitively,
 * so {@code optifine/COLORMAP/water.png} is consumed as the water
 * palette instead of silently dead, and an unreferenced PNG there is
 * warned about instead of ignored. The canonical lowercase folder
 * wins when both ship (root rank, then folder rank, then extension),
 * and the mcpatcher root shadows its optifine twin across spellings.
 * {@code assets}, the namespace and the channel name stay exact, and
 * lowercase packs resolve exactly as before.
 */
class McPatcherUppercaseColormapFolderContractTest {

    @Test
    void uppercaseColormapFolderIsConsumedAndWarned() {
        var colormaps = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/optifine/COLORMAP/water.png",
                "assets/minecraft/OPTIFINE/Colormap/grass.PNG"));
        assertEquals("assets/minecraft/optifine/COLORMAP/water.png",
                colormaps.get(CustomColors.Channel.WATER),
                "the returned path keeps the pack's actual spelling");
        assertEquals("assets/minecraft/OPTIFINE/Colormap/grass.PNG",
                colormaps.get(CustomColors.Channel.GRASS));

        var unsupported = McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/COLORMAP/water.png",
                "assets/minecraft/optifine/COLORMAP/custom.png"));
        assertEquals(List.of(
                "unreferenced colormap PNGs (assets/minecraft/optifine/COLORMAP/) x1"),
                unsupported,
                "the channel PNG is consumed, the custom PNG is warned, neither is dead");
    }

    @Test
    void lowercaseFolderAndMcpatcherRootWin() {
        var folder = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/optifine/COLORMAP/water.png",
                "assets/minecraft/optifine/colormap/water.PNG"));
        assertEquals("assets/minecraft/optifine/colormap/water.PNG",
                folder.get(CustomColors.Channel.WATER),
                "the canonical lowercase folder wins, outranking the extension");

        var root = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/OPTIFINE/colormap/water.png",
                "assets/minecraft/optifine/COLORMAP/water.png"));
        assertEquals("assets/minecraft/optifine/COLORMAP/water.png",
                root.get(CustomColors.Channel.WATER),
                "the canonical lowercase root outranks the folder spelling");

        var roots = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/MCPATCHER/COLORMAP/grass.png",
                "assets/minecraft/optifine/colormap/grass.png"));
        assertEquals("assets/minecraft/MCPATCHER/COLORMAP/grass.png",
                roots.get(CustomColors.Channel.GRASS),
                "the mcpatcher root shadows its optifine twin across spellings");
    }

    @Test
    void wrongFolderAndChannelStayDead() {
        var colormaps = McPatcherPackScanner.fixedNameColormaps(List.of(
                "assets/minecraft/optifine/colormaps/water.png",
                "assets/minecraft/optifine/COLORMAP/WATER.png",
                "ASSETS/minecraft/optifine/COLORMAP/grass.png",
                "assets/minecraft/optifine/colormap/foliage.png"));
        // Since #3186 the uppercase channel stem is consumed too, so the
        // COLORMAP/WATER.png entry resolves in the pack's own spelling,
        // and since #3198 the uppercase ASSETS segment resolves as well;
        // only the plural folder stays dead.
        assertEquals(3, colormaps.size(), colormaps.toString());
        assertEquals("assets/minecraft/optifine/COLORMAP/WATER.png",
                colormaps.get(CustomColors.Channel.WATER),
                "the uppercase stem under an uppercase folder resolves since #3186");
        assertEquals("ASSETS/minecraft/optifine/COLORMAP/grass.png",
                colormaps.get(CustomColors.Channel.GRASS),
                "the uppercase ASSETS segment resolves since #3198");
        assertEquals("assets/minecraft/optifine/colormap/foliage.png",
                colormaps.get(CustomColors.Channel.FOLIAGE),
                "the lowercase control resolves exactly as before");
        assertTrue(McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/colormap/water.png")).isEmpty());
    }
}
