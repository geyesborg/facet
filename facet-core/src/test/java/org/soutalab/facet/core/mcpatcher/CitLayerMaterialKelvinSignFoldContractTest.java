package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for kelvin-sign CIT armor layer materials: the
 * {@code texture.<material>_layer_N[_overlay]} name is a fixed ASCII
 * grammar recognised in any ASCII case, but
 * {@code String.toLowerCase} also folds the Kelvin sign (U+212A) to
 * {@code k}, so a kelvin-spelled material
 * ({@code texture.dar\u212a_layer_1=}) installed and resolved as the
 * plain {@code dark} sheet instead of refusing as a non-layer name
 * like any other garbled material. Layer-name lower-casing is
 * ASCII-only; uppercase ASCII materials, the duplicate-seat and
 * ambiguous-material refusals are unchanged.
 */
class CitLayerMaterialKelvinSignFoldContractTest {

    private static final String SOURCE = "assets/minecraft/optifine/cit/armor/diamond.properties";
    private static final String HEAD = "type=armor\nitems=minecraft:diamond_chestplate\n";

    private static String refusal(String text) {
        return CitRule.refusal(McPatcherProperties.parse(text));
    }

    @Test
    void kelvinMaterialRefusesAsNonLayerName() {
        String reason = refusal(HEAD + "texture.dar\u212a_layer_1=custom_top\n");
        assertNotNull(reason);
        assertTrue(reason.contains("texture.dar\u212a_layer_1="), reason);

        reason = refusal(HEAD + "texture.blac\u212a_layer_2_overlay=custom_legs\n");
        assertNotNull(reason);
        assertTrue(reason.contains("texture.blac\u212a_layer_2_overlay="), reason);

        // A kelvin twin of a plain sheet does not silently merge into it.
        reason = refusal(HEAD + "texture.dark_layer_1=a\ntexture.dar\u212a_layer_1=b\n");
        assertNotNull(reason);
        assertTrue(reason.contains("texture.dar\u212a_layer_1="), reason);
    }

    @Test
    void asciiMaterialsInAnyCaseStillInstall() {
        String plain = HEAD + "texture.dark_layer_1=custom_top\n";
        assertNull(refusal(plain));
        assertEquals("custom_top",
                CitRule.parse(McPatcherProperties.parse(plain), SOURCE)
                        .layerTextures().get("dark_layer_1"));

        String upper = HEAD + "texture.DIAMOND_LAYER_1=custom_top\n"
                + "texture.Diamond_Layer_2_Overlay=custom_legs\n";
        assertNull(refusal(upper));
        CitRule rule = CitRule.parse(McPatcherProperties.parse(upper), SOURCE);
        assertEquals("custom_top", rule.layerTextures().get("diamond_layer_1"));
        assertEquals("custom_legs", rule.layerTextures().get("diamond_layer_2_overlay"));

        // Same material in two ASCII cases is one sheet, not ambiguous.
        assertNull(refusal(HEAD + "texture.diamond_layer_1=a\ntexture.DIAMOND_layer_1=b\n"));
    }

    @Test
    void neighbouringLayerRefusalsUnchanged() {
        String ambiguous = HEAD + "texture.diamond_layer_1=a\ntexture.iron_layer_1=b\n";
        String reason = refusal(ambiguous);
        assertNotNull(reason);
        assertTrue(reason.contains("texture.iron_layer_1="), reason);

        assertNotNull(refusal(HEAD + "texture.diamond=a\n"));
        assertNotNull(refusal(HEAD + "texture.diamond_layer_1=\n"));
    }
}
