package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Uppercase {@code ASSETS/} pack spelling: {@code SkyLayer.resolveSource}
 * preserves it (bare names beside an {@code ASSETS/...} properties file,
 * the {@code ~/} form and a raw {@code ASSETS/...} reference), so the
 * armor seat must recognise the segment in any case when converting to a
 * resource location instead of deriving a dead
 * {@code minecraft:ASSETS/minecraft/...} sheet. Namespace and path
 * spelling stay the author's.
 */
class CitArmorUppercaseAssetsContractTest {

    private static CitRule rule(String properties, String sourceName) {
        return CitRule.parse(McPatcherProperties.parse(properties), sourceName);
    }

    @Test
    void bareTextureBesideUppercaseAssetsProperties() {
        CitRule rule = rule("type=armor\ntexture=diamond\n",
                "ASSETS/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_2.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, false));
    }

    @Test
    void rawUppercaseAssetsReferenceAndNamedSheet() {
        CitRule raw = rule(
                "type=armor\ntexture=ASSETS/minecraft/textures/models/armor/diamond\n",
                "assets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:textures/models/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(raw, CitArmorTextures.LAYER_MAIN, false));

        CitRule named = rule("type=armor\ntexture.diamond_layer_1=custom_top\n",
                "Assets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:optifine/cit/armor/custom_top.png",
                CitArmorTextures.textureFor(named, CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void lowercaseControlsUnchanged() {
        CitRule rule = rule("type=armor\ntexture=diamond\n",
                "assets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1_overlay.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, true));
    }
}
