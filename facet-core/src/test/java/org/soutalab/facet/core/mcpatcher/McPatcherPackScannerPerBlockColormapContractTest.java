package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Per-block colormap staging (#5816, slice 1): a
 * {@code colormap/blocks/*.properties} file has no consumer yet and
 * used to fall through every scanner branch — a {@code format=fixed}
 * file with no PNG produced no warning at all. The scanner now names
 * it in the warn-once unsupported list, aggregated per root with a
 * count. Full consumption (block-list matching seat,
 * {@code palette.block.*} keys, sampling) remains the later slice;
 * packs without the files see no change, and a lone
 * {@code colormap/blocks/*.png} still counts only as an unreferenced
 * colormap PNG.
 */
class McPatcherPackScannerPerBlockColormapContractTest {

    @Test
    void perBlockColormapPropertiesAreNamedUnsupported() {
        assertEquals(List.of(
                "per-block colormaps (assets/minecraft/optifine/colormap/blocks/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/colormap/blocks/reeds.properties")));
        assertEquals(List.of(
                "per-block colormaps (assets/somemod/mcpatcher/colormap/blocks/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/somemod/mcpatcher/colormap/blocks/oak.properties")));
    }

    @Test
    void filesAggregatePerRootWithACount() {
        assertEquals(List.of(
                "per-block colormaps (assets/minecraft/optifine/colormap/blocks/) x2"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/colormap/blocks/oak.properties",
                        "assets/minecraft/optifine/colormap/blocks/stone_and_ore.properties")));
    }

    @Test
    void foldersAndExtensionAreRecognisedInAnyAsciiCase() {
        assertEquals(List.of(
                "per-block colormaps (assets/minecraft/optifine/COLORMAP/BLOCKS/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/COLORMAP/BLOCKS/Reeds.PROPERTIES")));
    }

    @Test
    void lonePngStillCountsOnlyAsUnreferencedColormap() {
        assertEquals(List.of(
                "unreferenced colormap PNGs (assets/minecraft/optifine/colormap/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/colormap/blocks/sand.png")));
    }

    @Test
    void nestedOrMistypedFilesStayUnlisted() {
        assertEquals(List.of(), McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/colormap/blocks/nested/oak.properties",
                "assets/minecraft/optifine/colormap/blocks/.properties",
                "assets/minecraft/optifine/colormap/blocks/oak.txt",
                "assets/minecraft/optifine/colormap/oak.properties",
                "assets/minecraft/other/colormap/blocks/oak.properties",
                "colormap/blocks/oak.properties")));
    }

    @Test
    void packsWithoutPerBlockColormapsAreUnchanged() {
        assertEquals(List.of(
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/natural.properties",
                        "assets/minecraft/optifine/ctm/grass.properties")));
    }
}
