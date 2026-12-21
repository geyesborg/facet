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
 * A Windows-authored pack may ship {@code CTM/} or {@code CIT/} as the
 * kind folder under either root: the kind name is recognised
 * case-insensitively, so its rules are not silently dead in a zip or
 * on a case-sensitive filesystem. The canonical lowercase folder wins
 * when both ship (root spelling outranks kind spelling, which
 * outranks the extension), and the mcpatcher root shadows its
 * optifine twin across folder spellings. Lowercase packs scan
 * exactly as before.
 */
class McPatcherUppercaseKindFolderContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void uppercaseKindFoldersAreConsumed() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/CTM/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/MCPATCHER/Cit/armor.properties",
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=sheet\n",
                "assets/minecraft/optifine/CIT/cit.properties", "fade=0.5\n"));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(1, result.index().citRules().size(), result.skipped().toString());
        assertTrue(result.index().scannedProperties().contains(
                "assets/minecraft/optifine/CTM/glass.properties"),
                "the scanned path keeps the pack's actual spelling");
        // CIT/cit.properties is the global config, reported once,
        // not parsed as a bogus rule.
        assertEquals(1, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void lowercaseKindFolderWinsBothShip() throws IOException {
        var both = scan(Map.of(
                "assets/minecraft/optifine/CTM/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n",
                "assets/minecraft/optifine/ctm/glass.PROPERTIES",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n"));
        assertEquals(1, both.index().ctmRules().size(), both.skipped().toString());
        assertEquals(List.of("minecraft:glass"),
                both.index().ctmRules().get(0).rule().matchBlocks(),
                "kind-folder spelling outranks extension spelling");
    }

    @Test
    void mcpatcherRootShadowsOptifineAcrossKindSpellings() throws IOException {
        var roots = scan(Map.of(
                "assets/minecraft/mcpatcher/CTM/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:glass\n",
                "assets/minecraft/optifine/ctm/glass.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"));
        assertEquals(1, roots.index().ctmRules().size(), roots.skipped().toString());
        assertEquals(List.of("minecraft:glass"),
                roots.index().ctmRules().get(0).rule().matchBlocks(),
                "the mcpatcher root shadows its optifine twin across spellings");
    }
}
