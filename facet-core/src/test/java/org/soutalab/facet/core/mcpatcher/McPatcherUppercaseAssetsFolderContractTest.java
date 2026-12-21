package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A Windows-authored pack may ship {@code ASSETS/} as the top folder:
 * the assets segment is recognised case-insensitively for CTM/CIT
 * rules, {@code color.properties}, the global CIT config, fixed-name
 * colormaps and the emissive/natural root configs, so none of them
 * is silently dead in a zip or on a case-sensitive filesystem. The
 * canonical lowercase assets folder wins when both ship (assets rank
 * outranks root, kind/stem and extension), and the mcpatcher root
 * shadows its optifine twin across spellings. Lowercase packs scan
 * exactly as before.
 */
class McPatcherUppercaseAssetsFolderContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseAssetsRulesAreConsumed() throws IOException {
        var result = scan(Map.of(
                "ASSETS/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "ASSETS/minecraft/mcpatcher/cit/armor.properties",
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=sheet\n",
                "ASSETS/minecraft/optifine/color.properties",
                "grass=112233\n",
                "ASSETS/minecraft/optifine/cit.properties", "fade=0.5\n",
                "ASSETS/minecraft/optifine/emissive.properties", "suffix.emissive=_glow\n",
                "ASSETS/minecraft/optifine/natural.properties", "stone=1\n",
                "assets/minecraft/textures/blocks/stone.png", "",
                "assets/minecraft/textures/blocks/stone_glow.png", ""));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(1, result.index().citRules().size(), result.skipped().toString());
        assertTrue(result.index().scannedProperties().contains(
                "ASSETS/minecraft/optifine/ctm/glass.properties"),
                "the scanned path keeps the pack's actual spelling");
        assertNotNull(result.index().customColors());
        assertEquals(Map.of("assets/minecraft/textures/blocks/stone.png",
                        "assets/minecraft/textures/blocks/stone_glow.png"),
                result.index().emissiveTextures(),
                "ASSETS/.../emissive.properties declares the suffix");
        // Only the global CIT config and natural textures are
        // unsupported; both are reported, not silently dead.
        assertEquals(2, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void lowercaseAssetsAndMcpatcherRootWin() throws IOException {
        var both = scan(Map.of(
                "assets/minecraft/OPTIFINE/CTM/glass.PROPERTIES",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "ASSETS/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"));
        assertEquals(1, both.index().ctmRules().size(), both.skipped().toString());
        assertEquals(List.of("minecraft:glass"),
                both.index().ctmRules().get(0).rule().matchBlocks(),
                "exact assets outranks exact root/kind/extension");

        var roots = scan(Map.of(
                "ASSETS/minecraft/mcpatcher/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"));
        assertEquals(1, roots.index().ctmRules().size(), roots.skipped().toString());
        assertEquals(List.of("minecraft:glass"),
                roots.index().ctmRules().get(0).rule().matchBlocks(),
                "the mcpatcher root shadows its optifine twin across spellings");
    }

    @Test
    void uppercaseAssetsFixedNameColormapIsConsumed() {
        var colormaps = McPatcherPackScanner.fixedNameColormaps(List.of(
                "ASSETS/minecraft/optifine/colormap/water.png",
                "assets/minecraft/optifine/colormap/grass.png"));
        assertEquals("ASSETS/minecraft/optifine/colormap/water.png",
                colormaps.get(CustomColors.Channel.WATER));
        assertEquals("assets/minecraft/optifine/colormap/grass.png",
                colormaps.get(CustomColors.Channel.GRASS));

        var both = McPatcherPackScanner.fixedNameColormaps(List.of(
                "ASSETS/minecraft/optifine/colormap/water.png",
                "assets/minecraft/OPTIFINE/COLORMAP/WATER.PNG",
                "ASSETS/minecraft/mcpatcher/colormap/grass.png",
                "assets/minecraft/optifine/colormap/grass.png"));
        assertEquals("assets/minecraft/OPTIFINE/COLORMAP/WATER.PNG",
                both.get(CustomColors.Channel.WATER),
                "exact assets outranks exact root/folder/stem/extension");
        assertEquals("ASSETS/minecraft/mcpatcher/colormap/grass.png",
                both.get(CustomColors.Channel.GRASS),
                "the mcpatcher root shadows its optifine twin across spellings");
    }
}
