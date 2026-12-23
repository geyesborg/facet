package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract tests for Unicode case-fold armor sheet spellings: the
 * {@code assets} segment is a fixed ASCII word recognised in any
 * ASCII case when a resolved sheet converts to a
 * {@code namespace:path} location, but {@code equalsIgnoreCase} also
 * folds Unicode case, so a long-s {@code a\u017fsets/...} sheet
 * converted to the live {@code minecraft:...} location instead of
 * staying dead like any other mistyped segment. Matching is
 * ASCII-only; the {@code _overlay}/{@code _layer_} suffixes and
 * {@code .png} extension have no Unicode fold and move for parity.
 */
class CitArmorTexturesUnicodeCaseFoldContractTest {

    private static CitRule rule(String properties, String sourceName) {
        return CitRule.parse(McPatcherProperties.parse(properties), sourceName);
    }

    @Test
    void unicodeFoldAssetsSegmentStaysDead() {
        CitRule bare = rule("type=armor\ntexture=diamond\n",
                "a\u017fsets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:a\u017fsets/minecraft/optifine/cit/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(bare, CitArmorTextures.LAYER_MAIN, false),
                "long-s assets segment does not convert to the live location");

        CitRule raw = rule(
                "type=armor\ntexture=a\u017fsets/minecraft/textures/models/armor/diamond\n",
                "assets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:a\u017fsets/minecraft/textures/models/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(raw, CitArmorTextures.LAYER_MAIN, false),
                "raw long-s assets reference stays dead");

        CitRule named = rule("type=armor\ntexture.diamond_layer_1=custom_top\n",
                "asset\u017f/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:asset\u017f/minecraft/optifine/cit/armor/custom_top.png",
                CitArmorTextures.textureFor(named, CitArmorTextures.LAYER_MAIN, false),
                "named sheet under a long-s assets segment stays dead");
    }

    @Test
    void asciiSpellingsInAnyCaseStillResolve() {
        CitRule upper = rule("type=armor\ntexture=diamond\n",
                "ASSETS/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.png",
                CitArmorTextures.textureFor(upper, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_2.png",
                CitArmorTextures.textureFor(upper, CitArmorTextures.LAYER_LEGGINGS, false));

        CitRule raw = rule(
                "type=armor\ntexture=Assets/minecraft/textures/models/armor/diamond_LAYER_1.PNG\n",
                "assets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:textures/models/armor/diamond_LAYER_2.PNG",
                CitArmorTextures.textureFor(raw, CitArmorTextures.LAYER_LEGGINGS, false));
        assertEquals("minecraft:textures/models/armor/diamond_LAYER_1_OVERLAY.PNG",
                CitArmorTextures.textureFor(raw, CitArmorTextures.LAYER_MAIN, true));

        CitRule named = rule("type=armor\ntexture.diamond_layer_1=custom_top\n",
                "Assets/minecraft/optifine/cit/armor/diamond.properties");
        assertEquals("minecraft:optifine/cit/armor/custom_top.png",
                CitArmorTextures.textureFor(named, CitArmorTextures.LAYER_MAIN, false));
    }
}
