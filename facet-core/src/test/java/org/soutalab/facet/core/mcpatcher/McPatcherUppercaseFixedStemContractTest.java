package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A Windows-authored pack may ship {@code EMISSIVE.properties} /
 * {@code NATURAL.properties} / {@code COLOR.properties} /
 * {@code CIT.properties} at the mcpatcher/optifine root: the
 * fixed-name stem is recognised case-insensitively (as the extension
 * already was), so the declared emissive suffix applies, natural
 * textures are reported unsupported, and the color/CIT-global files
 * are scanned instead of all four being silently dead. The canonical
 * lowercase stem wins when both ship in one root, and the mcpatcher
 * root shadows its optifine twin across stem spellings.
 */
class McPatcherUppercaseFixedStemContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseStemsAreConsumedOrReported() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/EMISSIVE.properties", "suffix.emissive=_glow\n",
                "assets/minecraft/optifine/NATURAL.properties", "stone=1\n",
                "assets/minecraft/optifine/COLOR.properties", "palette.water=colormap/water.png\n",
                "assets/minecraft/optifine/CIT.properties", "method=average\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", "",
                "assets/minecraft/textures/blocks/stone_e.png", ""));
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_glow.png"),
                result.index().emissiveTextures(),
                "EMISSIVE.properties declares the suffix that pairs the sheets");
        assertEquals(List.of("assets/minecraft/optifine/CIT.properties",
                        "assets/minecraft/optifine/COLOR.properties"),
                result.index().scannedProperties(),
                "COLOR/CIT uppercase stems are scanned, actual spelling kept");
        assertTrue(result.unsupported().stream()
                        .anyMatch(entry -> entry.contains("natural textures")),
                "NATURAL.properties is reported, not silently dead: " + result.unsupported());
        assertTrue(result.unsupported().stream()
                        .anyMatch(entry -> entry.contains("CIT global properties")),
                "CIT.properties keys are reported: " + result.unsupported());
    }

    @Test
    void lowercaseStemAndMcpatcherRootWin() throws IOException {
        var both = scan(Map.of(
                "assets/minecraft/optifine/emissive.properties", "suffix.emissive=_low\n",
                "assets/minecraft/optifine/EMISSIVE.properties", "suffix.emissive=_glow\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_low.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", ""));
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_low.png"),
                both.index().emissiveTextures(),
                "the canonical lowercase stem wins when both ship");
        assertTrue(both.unsupported().isEmpty(),
                "the shadowed twin spelling is not reported: " + both.unsupported());

        var roots = scan(Map.of(
                "assets/minecraft/mcpatcher/EMISSIVE.properties", "suffix.emissive=_glow\n",
                "assets/minecraft/optifine/emissive.properties", "suffix.emissive=_low\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_low.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", ""));
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_glow.png"),
                roots.index().emissiveTextures(),
                "the mcpatcher root shadows its optifine twin across stem spellings");
        assertTrue(roots.unsupported().isEmpty(), roots.unsupported().toString());
    }

    @Test
    void stemRankBeatsExtensionRank() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/color.PROPERTIES", "palette.water=colormap/a.png\n",
                "assets/minecraft/optifine/COLOR.properties", "palette.water=colormap/b.png\n"));
        assertEquals(List.of("assets/minecraft/optifine/color.PROPERTIES"),
                result.index().scannedProperties(),
                "exact stem outranks exact extension when both spellings ship");
    }
}
