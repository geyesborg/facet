package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins the emissive twin rule the scanner resolves by canonical-path
 * lookup: an {@code optifine/emissive.properties} is shadowed only by
 * the {@code mcpatcher} twin in the same namespace (exact namespace
 * spelling), whatever case the twin's root and file name use. A config
 * in another namespace, or under a differently-cased namespace, stays
 * active and is reported when its declared suffix is not the applied
 * one.
 */
class EmissiveTwinLookupContractTest {

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void twinShadowsOnlyItsOwnNamespace() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/mcpatcher/emissive.properties", text("suffix.emissive=_glow\n"),
                "assets/minecraft/optifine/emissive.properties", text("suffix.emissive=_shine\n"),
                "assets/other/optifine/emissive.properties", text("suffix.emissive=_shine\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_shine.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        // The minecraft optifine copy is shadowed by its twin; the
        // other namespace has no twin, stays active, and its _shine
        // is not the applied _glow, so it is reported.
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                r.index().emissiveTextures());
        assertEquals(List.of("emissive texture config (assets/other/optifine/emissive.properties)"),
                r.unsupported());
    }

    @Test
    void twinRootAndFileCaseStillShadows() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/MCPATCHER/EMISSIVE.PROPERTIES", text("suffix.emissive=_glow\n"),
                "assets/minecraft/optifine/emissive.properties", text("suffix.emissive=_shine\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_shine.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void differentlyCasedNamespaceIsNotATwin() throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/Minecraft/optifine/emissive.properties", text("suffix.emissive=_shine\n"),
                "assets/minecraft/mcpatcher/emissive.properties", text("suffix.emissive=_glow\n"),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_shine.png", new byte[0]);
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        // Namespace spelling is exact, so neither config shadows the
        // other; the first active config in path order (Minecraft)
        // decides the suffix and the _glow copy is reported.
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/glowstone.png",
                        "assets/minecraft/textures/blocks/glowstone_shine.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(
                "emissive texture config (assets/minecraft/mcpatcher/emissive.properties)"),
                r.unsupported());
    }
}
