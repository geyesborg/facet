package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins any-case recognition of the {@code suffix.emissive} key in
 * {@code emissive.properties}: the filename extension already folds
 * case ({@code emissive.PROPERTIES}), and the CIT/CTM/Custom Sky/
 * Random Mobs keys recognise any-case, so {@code SUFFIX.EMISSIVE=}
 * must declare the suffix instead of keeping the default {@code _e}
 * pairing and staying on the unsupported list. The exact canonical
 * spelling wins when both ship in one file; invalid values and
 * unknown keys keep their existing handling.
 */
class EmissiveUppercaseSuffixKeyContractTest {

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static McPatcherPackScanner.Result scan(String config) throws IOException {
        Map<String, byte[]> pack = Map.of(
                "assets/minecraft/optifine/emissive.properties", text(config),
                "assets/minecraft/textures/blocks/redstone_ore.png", new byte[0],
                "assets/minecraft/textures/blocks/redstone_ore_glow.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone.png", new byte[0],
                "assets/minecraft/textures/blocks/glowstone_e.png", new byte[0]);
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseSuffixKeyDeclaresSuffixAndLeavesUnsupportedList() throws IOException {
        McPatcherPackScanner.Result r = scan("SUFFIX.EMISSIVE=_glow\n");
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void mixedCaseSuffixKeyDeclaresSuffix() throws IOException {
        McPatcherPackScanner.Result r = scan("Suffix.Emissive=_glow\n");
        assertEquals(1, r.index().emissiveTextures().size());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void canonicalSpellingWinsWhenBothShip() throws IOException {
        McPatcherPackScanner.Result r = scan(
                "SUFFIX.EMISSIVE=_shine\nsuffix.emissive=_glow\n");
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/redstone_ore.png",
                        "assets/minecraft/textures/blocks/redstone_ore_glow.png"),
                r.index().emissiveTextures());
        assertEquals(List.of(), r.unsupported());
    }

    @Test
    void invalidUppercaseSuffixAndUnknownKeysStayReported() throws IOException {
        McPatcherPackScanner.Result invalid = scan("SUFFIX.EMISSIVE=../x\n");
        assertEquals(Map.of(
                "assets/minecraft/textures/blocks/glowstone.png",
                        "assets/minecraft/textures/blocks/glowstone_e.png"),
                invalid.index().emissiveTextures());
        assertEquals(List.of(
                "emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                invalid.unsupported());

        McPatcherPackScanner.Result unknown = scan(
                "SUFFIX.EMISSIVE=_glow\nsuffix.other=_x\n");
        assertEquals(1, unknown.index().emissiveTextures().size());
        assertEquals(List.of(
                "emissive texture config (assets/minecraft/optifine/emissive.properties)"),
                unknown.unsupported());
    }
}
