package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A Windows-authored pack may ship {@code OPTIFINE/} or
 * {@code MCPATCHER/} as the root folder: the root name is recognised
 * case-insensitively for CTM/CIT rules, {@code color.properties}, the
 * global CIT config, fixed-name colormaps and the emissive/natural
 * root configs, so none of them is silently dead in a zip or on a
 * case-sensitive filesystem. The canonical lowercase root wins when
 * both ship, and the mcpatcher root shadows its optifine twin across
 * spellings. Lowercase packs scan exactly as before.
 */
class McPatcherUppercaseRootFolderContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseRootRulesAreConsumed() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/OPTIFINE/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/MCPATCHER/cit/armor.properties",
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=sheet\n",
                "assets/minecraft/OPTIFINE/color.properties",
                "grass=112233\n",
                "assets/minecraft/OPTIFINE/cit.properties", "fade=0.5\n",
                "assets/minecraft/OPTIFINE/emissive.properties", "suffix.emissive=_glow\n",
                "assets/minecraft/OPTIFINE/natural.properties", "stone=1\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", ""));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(1, result.index().citRules().size(), result.skipped().toString());
        assertTrue(result.index().scannedProperties().contains(
                "assets/minecraft/OPTIFINE/ctm/glass.properties"),
                "the scanned path keeps the pack's actual spelling");
        assertNotNull(result.index().customColors());
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_glow.png"),
                result.index().emissiveTextures(),
                "OPTIFINE/emissive.properties declares the suffix");
        // Only the global CIT config and natural textures are
        // unsupported; both are reported, not silently dead.
        assertEquals(2, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void lowercaseRootAndMcpatcherRootWin() throws IOException {
        var both = scan(Map.of(
                "assets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/OPTIFINE/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"));
        assertEquals(1, both.index().ctmRules().size(), both.skipped().toString());
        assertEquals(java.util.List.of("minecraft:glass"),
                both.index().ctmRules().get(0).rule().matchBlocks(),
                "the canonical lowercase root wins when both ship");

        var roots = scan(Map.of(
                "assets/minecraft/MCPATCHER/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"));
        assertEquals(1, roots.index().ctmRules().size(), roots.skipped().toString());
        assertEquals(java.util.List.of("minecraft:glass"),
                roots.index().ctmRules().get(0).rule().matchBlocks(),
                "the mcpatcher root shadows its optifine twin across spellings");
    }

    @Test
    void uppercaseRootFixedNameColormapIsConsumed() {
        var colormaps = McPatcherPackScanner.fixedNameColormaps(java.util.List.of(
                "assets/minecraft/OPTIFINE/colormap/water.png",
                "assets/minecraft/optifine/colormap/grass.png"));
        assertEquals("assets/minecraft/OPTIFINE/colormap/water.png",
                colormaps.get(CustomColors.Channel.WATER));
        assertEquals("assets/minecraft/optifine/colormap/grass.png",
                colormaps.get(CustomColors.Channel.GRASS));

        var both = McPatcherPackScanner.fixedNameColormaps(java.util.List.of(
                "assets/minecraft/OPTIFINE/colormap/water.png",
                "assets/minecraft/optifine/colormap/water.png",
                "assets/minecraft/MCPATCHER/colormap/grass.png",
                "assets/minecraft/optifine/colormap/grass.png"));
        assertEquals("assets/minecraft/optifine/colormap/water.png",
                both.get(CustomColors.Channel.WATER),
                "the canonical lowercase root wins when both ship");
        assertEquals("assets/minecraft/MCPATCHER/colormap/grass.png",
                both.get(CustomColors.Channel.GRASS),
                "the mcpatcher root shadows its optifine twin across spellings");
    }
}
