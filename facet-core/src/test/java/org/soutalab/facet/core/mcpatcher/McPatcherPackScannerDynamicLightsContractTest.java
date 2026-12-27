package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Dynamic-lights staging (#5883, slice 1): a pack-shipped root
 * {@code dynamic_lights.properties} has no consumer yet, so the scanner
 * names it in the warn-once unsupported list — as it already does for
 * {@code natural.properties} — instead of silently ignoring it. Full
 * consumption (mod-jar enumeration, precedence against Facet's config
 * overrides, grammar edges) remains the later slice; packs without the
 * file see no change.
 */
class McPatcherPackScannerDynamicLightsContractTest {

    @Test
    void rootDynamicLightsConfigIsNamedUnsupported() {
        assertEquals(List.of(
                "dynamic lights config (assets/minecraft/optifine/dynamic_lights.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/dynamic_lights.properties")));
        assertEquals(List.of(
                "dynamic lights config (assets/somemod/mcpatcher/dynamic_lights.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/somemod/mcpatcher/dynamic_lights.properties")));
    }

    @Test
    void stemIsRecognisedInAnyAsciiCase() {
        assertEquals(List.of(
                "dynamic lights config (assets/minecraft/optifine/dynamic_lights.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/Dynamic_Lights.PROPERTIES")));
    }

    @Test
    void bothRootsAreEachNamedOnceWithoutACountSuffix() {
        assertEquals(List.of(
                "dynamic lights config (assets/minecraft/mcpatcher/dynamic_lights.properties)",
                "dynamic lights config (assets/minecraft/optifine/dynamic_lights.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/dynamic_lights.properties",
                        "assets/minecraft/mcpatcher/dynamic_lights.properties")));
    }

    @Test
    void nestedOrMistypedFilesStayUnlisted() {
        assertEquals(List.of(), McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/ctm/dynamic_lights.properties",
                "assets/minecraft/optifine/dynamic_lights2.properties",
                "assets/minecraft/optifine/dynamic_lights.txt",
                "assets/minecraft/other/dynamic_lights.properties",
                "dynamic_lights.properties")));
    }

    @Test
    void packsWithoutDynamicLightsAreUnchanged() {
        assertEquals(List.of(
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/natural.properties",
                        "assets/minecraft/optifine/ctm/grass.properties")));
    }
}
