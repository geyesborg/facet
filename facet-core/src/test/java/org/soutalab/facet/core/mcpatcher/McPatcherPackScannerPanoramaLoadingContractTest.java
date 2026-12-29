package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Custom panorama / loading-screen staging (#5900, slice 1): neither
 * form has a consumer yet, so the scanner names each dead part in the
 * warn-once unsupported list instead of lumping it under the generic
 * "custom GUI" label that stages container screens (#2763). The counts
 * partition the old custom-GUI total; weighted alternate selection,
 * blur/overlay and per-dimension loading art remain the later slices.
 */
class McPatcherPackScannerPanoramaLoadingContractTest {

    @Test
    void panoramaConfigAndAlternatesAreNamedTogether() {
        assertEquals(List.of(
                "custom panorama (assets/minecraft/optifine/gui/background*/) x4"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/background.properties",
                        "assets/minecraft/optifine/gui/background1/panorama_0.png",
                        "assets/minecraft/optifine/gui/background1/background.properties",
                        "assets/minecraft/optifine/gui/background2/panorama_5.png")));
    }

    @Test
    void loadingScreensAreNamedWithTheirFiles() {
        assertEquals(List.of(
                "custom loading screens (assets/minecraft/optifine/gui/loading/) x3"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/loading/loading.properties",
                        "assets/minecraft/optifine/gui/loading/background-1.png",
                        "assets/minecraft/optifine/gui/loading/background1.png")));
    }

    @Test
    void countsPartitionTheOldCustomGuiTotal() {
        // 2 panorama + 1 loading + 2 container files: three labels, no
        // file counted twice, container GUI keeps its existing label.
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/gui/) x2",
                "custom loading screens (assets/minecraft/optifine/gui/loading/) x1",
                "custom panorama (assets/minecraft/optifine/gui/background*/) x2"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/container/inventory.properties",
                        "assets/minecraft/optifine/gui/container/inventory.png",
                        "assets/minecraft/optifine/gui/background.properties",
                        "assets/minecraft/optifine/gui/background1/panorama_0.png",
                        "assets/minecraft/optifine/gui/loading/background0.png")));
    }

    @Test
    void bothRootsAreEachNamed() {
        assertEquals(List.of(
                "custom loading screens (assets/minecraft/mcpatcher/gui/loading/) x1",
                "custom panorama (assets/minecraft/optifine/gui/background*/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/background3/panorama_0.png",
                        "assets/minecraft/mcpatcher/gui/loading/loading.properties")));
    }

    @Test
    void asciiCaseVariantsAreRecognised() {
        assertEquals(List.of(
                "custom loading screens (assets/minecraft/optifine/GUI/LOADING/) x1",
                "custom panorama (assets/minecraft/optifine/GUI/background*/) x2"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/GUI/Background.PROPERTIES",
                        "assets/minecraft/optifine/GUI/BACKGROUND1/PANORAMA_0.PNG",
                        "assets/minecraft/optifine/GUI/LOADING/background-1.png")));
    }

    @Test
    void lookalikesStayGenericCustomGui() {
        // Digits only after the stem, and ASCII matching: a dotless-i
        // loading folder is not the documented form.
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/gui/) x5"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/background/panorama_0.png",
                        "assets/minecraft/optifine/gui/backgroundX/panorama_0.png",
                        "assets/minecraft/optifine/gui/background1a/panorama_0.png",
                        "assets/minecraft/optifine/gui/background.txt",
                        "assets/minecraft/optifine/gui/load\u0131ng/background0.png")));
    }

    @Test
    void backgroundZeroAlternateIsNamed() {
        assertEquals(List.of(
                "custom panorama (assets/minecraft/optifine/gui/background*/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/gui/background0/panorama_0.png")));
    }

    @Test
    void packsUsingNeitherFormAreUnchanged() {
        assertEquals(List.of(
                "custom GUI (assets/minecraft/optifine/gui/) x2",
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/natural.properties",
                        "assets/minecraft/optifine/gui/container/inventory.properties",
                        "assets/minecraft/optifine/gui/container/inventory.png",
                        "assets/minecraft/optifine/ctm/glass.properties")));
    }
}
