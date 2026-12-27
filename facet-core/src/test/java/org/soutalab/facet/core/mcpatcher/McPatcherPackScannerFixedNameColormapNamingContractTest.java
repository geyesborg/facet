package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Fixed-name colormap naming (#5683, slice 1): the documented
 * fixed-name colormaps beyond the consumed grass/foliage/water
 * channels (durability, redstone, pine, birch, swampgrass,
 * swampfoliage, pumpkinstem, melonstem, xporb, lavadrop,
 * myceliumparticle, underwater, underlava, fog0, sky0) have no
 * consumer yet and used to be lumped into the generic
 * "unreferenced colormap PNGs" bucket, so a pack author could not
 * tell a declared feature Facet drops from an orphan file. The
 * scanner now names each one in the warn-once unsupported list.
 * The consumer seats remain later slices; unknown stems, nested
 * files and declared palettes are unchanged.
 */
class McPatcherPackScannerFixedNameColormapNamingContractTest {

    @Test
    void knownFixedNamesAreNamedIndividually() {
        assertEquals(List.of(
                "fixed-name colormap durability.png (assets/minecraft/optifine/colormap/) x1",
                "fixed-name colormap pine.png (assets/minecraft/optifine/colormap/) x1",
                "fixed-name colormap redstone.png (assets/minecraft/optifine/colormap/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/colormap/redstone.png",
                        "assets/minecraft/optifine/colormap/durability.png",
                        "assets/minecraft/optifine/colormap/pine.png",
                        "assets/minecraft/optifine/colormap/grass.png")));
    }

    @Test
    void everyDocumentedFixedNameIsNamed() {
        List<String> stems = List.of(
                "durability", "redstone", "pine", "birch", "swampgrass",
                "swampfoliage", "pumpkinstem", "melonstem", "xporb",
                "lavadrop", "myceliumparticle", "underwater", "underlava",
                "fog0", "sky0");
        for (String stem : stems) {
            assertEquals(List.of(
                    "fixed-name colormap " + stem
                            + ".png (assets/minecraft/mcpatcher/colormap/) x1"),
                    McPatcherPackScanner.unsupportedFeatures(List.of(
                            "assets/minecraft/mcpatcher/colormap/" + stem + ".png")),
                    stem);
        }
    }

    @Test
    void stemFolderAndExtensionAreRecognisedInAnyAsciiCase() {
        assertEquals(List.of(
                "fixed-name colormap durability.png (assets/minecraft/optifine/COLORMAP/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/COLORMAP/Durability.PNG")));
    }

    @Test
    void unknownNestedAndLookalikeStemsStayUnreferenced() {
        assertEquals(List.of(
                "unreferenced colormap PNGs (assets/minecraft/optifine/colormap/) x3"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/colormap/orphan.png",
                        "assets/minecraft/optifine/colormap/blocks/durability.png",
                        // Dotless-i lookalike: not the ASCII stem Facet
                        // would ever consume, so it stays an orphan.
                        "assets/minecraft/optifine/colormap/p\u0131ne.png")));
    }

    @Test
    void declaredPaletteFileStaysConsumedAndUnreported() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("grass.palette=colormap/durability.png\n"));
        assertEquals(List.of(), McPatcherPackScanner.unsupportedFeatures(
                List.of("assets/minecraft/mcpatcher/colormap/durability.png"),
                colors,
                List.of("assets/minecraft/mcpatcher/color.properties")));
    }

    @Test
    void packsWithoutFixedNamesAreUnchanged() {
        assertEquals(List.of(
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/natural.properties",
                        "assets/minecraft/optifine/colormap/grass.png",
                        "assets/minecraft/optifine/ctm/grass.properties")));
    }
}
