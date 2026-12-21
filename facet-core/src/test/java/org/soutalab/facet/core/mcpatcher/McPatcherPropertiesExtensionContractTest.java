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
 * A Windows-authored pack may ship {@code glass.PROPERTIES}: the
 * .properties extension is recognised case-insensitively for CTM/CIT
 * rules, {@code color.properties} and the global CIT config (stem and
 * directories exact), the canonical lowercase spelling wins when both
 * ship, and the mcpatcher root shadows its optifine twin across
 * spellings. Lowercase packs scan exactly as before.
 */
class McPatcherPropertiesExtensionContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseExtensionRulesAreConsumed() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/ctm/glass.PROPERTIES",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/optifine/ctm/block_stone.Properties",
                "method=fixed\ntiles=0\n",
                "assets/minecraft/optifine/cit/armor.PROPERTIES",
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=sheet\n",
                "assets/minecraft/optifine/color.PROPERTIES",
                "grass=112233\ngrass.palette=colormap/custom.png\n",
                "assets/minecraft/optifine/colormap/custom.png", "",
                "assets/minecraft/optifine/cit.PROPERTIES", "fade=0.5\n"));
        assertEquals(2, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(1, result.index().citRules().size(), result.skipped().toString());
        assertTrue(result.index().scannedProperties().contains(
                "assets/minecraft/optifine/ctm/glass.PROPERTIES"),
                "the scanned path keeps the pack's actual spelling");
        assertEquals(List.of("stone"), result.index().ctmRules().stream()
                .filter(r -> r.propertiesPath().endsWith("block_stone.Properties"))
                .findFirst().orElseThrow().inferredMatchBlocks(),
                "block_<name> inference recognises the extension too");
        assertNotNull(result.index().customColors());
        assertEquals(0x112233, result.index().customColors()
                .resolve(CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x999999));
        // The declared palette beside color.PROPERTIES is consumed, not
        // reported; only the global CIT config is unsupported.
        assertEquals(1, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.unsupported().get(0).contains("cit.PROPERTIES: fade"),
                result.unsupported().toString());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void lowercaseSpellingAndMcpatcherRootWin() throws IOException {
        var both = scan(Map.of(
                "assets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/optifine/ctm/glass.PROPERTIES",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n",
                "assets/minecraft/optifine/cit/cit.PROPERTIES", "method=average\n"));
        assertEquals(1, both.index().ctmRules().size(), both.skipped().toString());
        assertEquals(List.of("minecraft:glass"),
                both.index().ctmRules().get(0).rule().matchBlocks(),
                "the canonical lowercase spelling wins when both ship");
        assertEquals(0, both.index().citRules().size(),
                "cit/cit.PROPERTIES is global config, not a rule");
        assertEquals(1, both.unsupported().size(), both.unsupported().toString());

        var roots = scan(Map.of(
                "assets/minecraft/mcpatcher/ctm/glass.PROPERTIES",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"));
        assertEquals(1, roots.index().ctmRules().size(), roots.skipped().toString());
        assertEquals(List.of("minecraft:glass"),
                roots.index().ctmRules().get(0).rule().matchBlocks(),
                "the mcpatcher root shadows its optifine twin across spellings");
    }
}
