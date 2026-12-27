package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Better Grass staging (#5845, slice 1): a root
 * {@code bettergrass.properties} has no consumer yet, so the scanner
 * names it in the warn-once unsupported list — as it already does for
 * {@code natural.properties} — instead of silently ignoring it. The
 * terrain-meshing consumer remains deferred; packs without the file
 * see no change.
 */
class McPatcherPackScannerBetterGrassContractTest {

    @Test
    void rootBetterGrassConfigIsNamedUnsupported() {
        assertEquals(List.of(
                "better grass (assets/minecraft/optifine/bettergrass.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/bettergrass.properties")));
        assertEquals(List.of(
                "better grass (assets/minecraft/mcpatcher/bettergrass.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/mcpatcher/bettergrass.properties")));
    }

    @Test
    void stemIsRecognisedInAnyAsciiCase() {
        assertEquals(List.of(
                "better grass (assets/minecraft/optifine/bettergrass.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/BetterGrass.PROPERTIES")));
    }

    @Test
    void bothRootsAreEachNamedOnceWithoutACountSuffix() {
        assertEquals(List.of(
                "better grass (assets/minecraft/mcpatcher/bettergrass.properties)",
                "better grass (assets/minecraft/optifine/bettergrass.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/bettergrass.properties",
                        "assets/minecraft/mcpatcher/bettergrass.properties")));
    }

    @Test
    void nestedOrMistypedFilesStayUnlisted() {
        assertEquals(List.of(), McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/ctm/bettergrass.properties",
                "assets/minecraft/optifine/bettergrass2.properties",
                "assets/minecraft/optifine/bettergrass.txt",
                "assets/minecraft/other/bettergrass.properties",
                "bettergrass.properties")));
    }

    @Test
    void packsWithoutBetterGrassAreUnchanged() {
        assertEquals(List.of(
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/natural.properties",
                        "assets/minecraft/optifine/ctm/grass.properties")));
    }
}
