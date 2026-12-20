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
 * The global CIT config ({@code cit/cit.properties}, or the root
 * {@code cit.properties} spelling) carries method/cap/fade/useGlint,
 * which govern type=enchantment blending and the default glint —
 * neither implemented (only type=armor rules run). It used to be
 * mis-parsed as a CIT rule and refused as a bogus type=item rule, or
 * invisible at the root. It is now recognised as global config,
 * excluded from rules and refusals, and its keys are recorded in
 * {@code unsupported()} so the caller warns once naming them.
 */
class CitGlobalPropertiesContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((path, text) -> pack.put(path, text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void citFolderGlobalConfigRecordedNotRefusedAsRule() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/cit/cit.properties",
                "method=average\ncap=2\nuseGlint=false\n"));
        assertEquals(0, result.index().citRules().size());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
        assertTrue(result.refusals().isEmpty(), result.refusals().toString());
        assertEquals(List.of("CIT global properties "
                + "(assets/minecraft/optifine/cit/cit.properties: cap, method, useGlint"
                + " — enchantment blending/glint config is not implemented)"),
                result.unsupported());
    }

    @Test
    void rootGlobalConfigRecorded() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/mcpatcher/cit.properties", "fade=0.5\n"));
        assertEquals(1, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.unsupported().get(0).contains("cit.properties: fade"),
                result.unsupported().toString());
        assertTrue(result.refusals().isEmpty(), result.refusals().toString());
    }

    @Test
    void emptyGlobalConfigStaysSilentAndArmorRuleStillScans() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/optifine/cit/cit.properties", "# nothing declared\n",
                "assets/minecraft/optifine/cit/armor.properties",
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=sheet\n"));
        assertEquals(1, result.index().citRules().size(), result.skipped().toString());
        assertTrue(result.unsupported().isEmpty(), result.unsupported().toString());
        assertTrue(result.refusals().isEmpty(), result.refusals().toString());
    }

    @Test
    void mcpatcherGlobalConfigShadowsOptifineTwin() throws IOException {
        var result = scan(Map.of(
                "assets/minecraft/mcpatcher/cit/cit.properties", "method=cycle\n",
                "assets/minecraft/optifine/cit/cit.properties", "method=average\ncap=3\n"));
        assertEquals(1, result.unsupported().size(), result.unsupported().toString());
        assertTrue(result.unsupported().get(0).contains("mcpatcher/cit/cit.properties: method"),
                result.unsupported().toString());
    }
}
