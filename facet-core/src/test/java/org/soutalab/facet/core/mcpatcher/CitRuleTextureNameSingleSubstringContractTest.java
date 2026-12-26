package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 257 under #1822: the named-sheet scans in {@code parse} and
 * {@code layerTextures} cut the {@code texture.<name>} name out of the
 * key twice per entry (once for the layer-seat test, once for the
 * lower-cased map key), and the duplicate-seat refusal lower-cased the
 * name twice. Each name is now cut and lowered once and reused. These
 * pins hold the answers exact: lower-cased sheet keys in file order,
 * blank and non-layer entries skipped by {@code parse}, two materials
 * naming one seat still refusing whole, and the same material spelled
 * in two cases still naming one sheet.
 */
class CitRuleTextureNameSingleSubstringContractTest {

    private static final String SOURCE = "assets/minecraft/optifine/cit/armor/diamond.properties";
    private static final String HEAD = "type=armor\nitems=minecraft:diamond_chestplate\n";

    @Test
    void namedSheetsKeepLoweredKeysAndFileOrder() {
        CitRule rule = CitRule.parse(McPatcherProperties.parse(HEAD
                + "texture.DIAMOND_LAYER_1= custom_top \n"
                + "texture.Diamond_Layer_2=custom_legs\n"
                + "texture.diamond_layer_1_overlay=custom_trim\n"), SOURCE);
        assertEquals(Map.of(
                "diamond_layer_1", "custom_top",
                "diamond_layer_2", "custom_legs",
                "diamond_layer_1_overlay", "custom_trim"), rule.layerTextures());
        assertEquals(List.of("diamond_layer_1", "diamond_layer_2", "diamond_layer_1_overlay"),
                List.copyOf(rule.layerTextures().keySet()));
    }

    @Test
    void blankAndNonLayerEntriesAreSkippedByParse() {
        CitRule rule = CitRule.parse(McPatcherProperties.parse(HEAD
                + "texture.diamond_layer_1=\n"
                + "texture.diamond=not_a_layer\n"
                + "texture.iron_layer_2=custom_legs\n"), SOURCE);
        assertEquals(Map.of("iron_layer_2", "custom_legs"), rule.layerTextures());
    }

    @Test
    void twoMaterialsNamingOneSeatStillRefuseWhole() {
        String reason = CitRule.refusal(McPatcherProperties.parse(HEAD
                + "texture.DIAMOND_layer_1=a\ntexture.IRON_layer_1=b\n"));
        assertNotNull(reason);
        assertTrue(reason.contains("texture.IRON_layer_1="), reason);
        assertTrue(reason.contains("texture.diamond_layer_1="), reason);
        assertTrue(reason.contains("layer_1"), reason);
    }

    @Test
    void sameMaterialInTwoCasesStillNamesOneSheet() {
        assertNull(CitRule.refusal(McPatcherProperties.parse(HEAD
                + "texture.DIAMOND_layer_1=a\ntexture.diamond_LAYER_1=b\n")));
    }
}
