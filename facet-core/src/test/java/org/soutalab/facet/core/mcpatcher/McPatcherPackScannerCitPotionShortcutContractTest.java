package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * CIT potion shortcut staging (#5777, slice 1): the filename-only
 * {@code cit/potion/normal|splash|linger/<effect>.png} form has no
 * consumer yet and is never scanned as a rule, so the scanner names it
 * in the warn-once unsupported list instead of silently ignoring it.
 * Honouring it (filename-to-effect mapping on the type=item seat,
 * #2765) and the {@code texture.<name>=} alternate keys remain later
 * slices; packs without the shortcut textures see no change.
 */
class McPatcherPackScannerCitPotionShortcutContractTest {

    @Test
    void potionShortcutTexturesAreNamedUnsupportedWithACount() {
        assertEquals(List.of(
                "CIT potion shortcut textures (assets/minecraft/optifine/cit/potion/) x3"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/cit/potion/normal/regeneration.png",
                        "assets/minecraft/optifine/cit/potion/splash/poison.png",
                        "assets/minecraft/optifine/cit/potion/linger/other.png")));
        assertEquals(List.of(
                "CIT potion shortcut textures (assets/somemod/mcpatcher/cit/potion/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/somemod/mcpatcher/cit/potion/normal/water.png")));
    }

    @Test
    void segmentsAreRecognisedInAnyAsciiCase() {
        assertEquals(List.of(
                "CIT potion shortcut textures (assets/minecraft/optifine/CIT/Potion/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/CIT/Potion/NORMAL/Empty.PNG")));
    }

    @Test
    void bothRootsAreEachNamedOnce() {
        assertEquals(List.of(
                "CIT potion shortcut textures (assets/minecraft/mcpatcher/cit/potion/) x1",
                "CIT potion shortcut textures (assets/minecraft/optifine/cit/potion/) x1"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/cit/potion/normal/other.png",
                        "assets/minecraft/mcpatcher/cit/potion/normal/other.png")));
    }

    @Test
    void nonShortcutCitPathsStayUnlisted() {
        assertEquals(List.of(), McPatcherPackScanner.unsupportedFeatures(List.of(
                "assets/minecraft/optifine/cit/potion/normal/regeneration.properties",
                "assets/minecraft/optifine/cit/potion/normal/.png",
                "assets/minecraft/optifine/cit/potion/other/regeneration.png",
                "assets/minecraft/optifine/cit/potion/regeneration.png",
                "assets/minecraft/optifine/cit/potion/normal/deep/regeneration.png",
                "assets/minecraft/optifine/cit/sword.properties",
                "assets/minecraft/other/cit/potion/normal/other.png",
                "cit/potion/normal/other.png")));
    }

    @Test
    void packsWithoutPotionShortcutsAreUnchanged() {
        assertEquals(List.of(
                "natural textures (assets/minecraft/optifine/natural.properties)"),
                McPatcherPackScanner.unsupportedFeatures(List.of(
                        "assets/minecraft/optifine/natural.properties",
                        "assets/minecraft/optifine/cit/sword.properties")));
    }
}
