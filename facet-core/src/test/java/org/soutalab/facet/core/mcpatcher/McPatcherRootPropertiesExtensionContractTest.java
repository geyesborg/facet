package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A Windows-authored pack may ship {@code emissive.PROPERTIES} /
 * {@code natural.PROPERTIES} at the mcpatcher/optifine root: the
 * extension is recognised case-insensitively (stem exact), so the
 * declared emissive suffix applies and natural textures are reported
 * unsupported instead of both being silently dead. The lowercase
 * spelling wins when both ship in one root, and the mcpatcher root
 * shadows its optifine twin across spellings.
 */
class McPatcherRootPropertiesExtensionContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseEmissiveDeclaresSuffixAndNaturalIsReported() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/emissive.PROPERTIES", "suffix.emissive=_glow\n",
                "assets/minecraft/optifine/natural.PROPERTIES", "stone=1\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", "",
                "assets/minecraft/textures/blocks/stone_e.png", ""));
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_glow.png"),
                result.index().emissiveTextures(),
                "emissive.PROPERTIES declares the suffix that pairs the sheets");
        assertEquals(1, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.unsupported().get(0).contains("natural textures"),
                "natural.PROPERTIES is reported, not silently dead: " + result.unsupported());
    }

    @Test
    void lowercaseSpellingAndMcpatcherRootWin() throws IOException {
        var both = scan(Map.of(
                "assets/minecraft/optifine/emissive.properties", "suffix.emissive=_low\n",
                "assets/minecraft/optifine/emissive.PROPERTIES", "suffix.emissive=_glow\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_low.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", ""));
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_low.png"),
                both.index().emissiveTextures(),
                "the canonical lowercase spelling wins when both ship");
        assertTrue(both.unsupported().isEmpty(),
                "the shadowed twin spelling is not reported: " + both.unsupported());

        var roots = scan(Map.of(
                "assets/minecraft/mcpatcher/emissive.PROPERTIES", "suffix.emissive=_glow\n",
                "assets/minecraft/optifine/emissive.properties", "suffix.emissive=_low\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_low.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", ""));
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_glow.png"),
                roots.index().emissiveTextures(),
                "the mcpatcher root shadows its optifine twin across spellings");
        assertTrue(roots.unsupported().isEmpty(), roots.unsupported().toString());
    }
}
