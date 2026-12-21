package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Named armor layer sheets ({@code texture.<material>_layer_1/2[_overlay]})
 * install and resolve per layer seat instead of refusing the whole rule;
 * the bare {@code texture=} form stays the fallback for unnamed seats.
 */
class CitLayerTextureContractTest {

    private static final String SOURCE = "assets/minecraft/optifine/cit/armor/diamond.properties";

    private static CitRule rule(String text) {
        assertNull(CitRule.refusal(McPatcherProperties.parse(text)), text);
        return CitRule.parse(McPatcherProperties.parse(text), SOURCE);
    }

    @Test
    void namedSheetsResolvePerLayerWithoutBareTexture() {
        CitRule rule = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture.diamond_layer_1=custom_top\n"
                + "texture.diamond_layer_2=custom_legs.png\n");
        assertEquals("minecraft:optifine/cit/armor/custom_top.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/custom_legs.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, false));
        // No overlay sheet named and no bare texture to derive one from.
        assertNull(CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, true));
    }

    @Test
    void namedSheetWinsAndBareTextureFallsBackForOtherSeats() {
        CitRule rule = rule("type=armor\nitems=minecraft:leather_chestplate\n"
                + "texture=leather\n"
                + "texture.leather_layer_1_overlay=dyed_trim\n");
        assertEquals("minecraft:optifine/cit/armor/dyed_trim.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, true));
        assertEquals("minecraft:optifine/cit/armor/leather_layer_1.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/leather_layer_2.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, false));
    }

    @Test
    void ambiguousOrNonLayerNamedSheetsRefuseWhole() {
        String ambiguous = "type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture.diamond_layer_1=a\ntexture.iron_layer_1=b\n";
        String reason = CitRule.refusal(McPatcherProperties.parse(ambiguous));
        assertNotNull(reason);
        assertTrue(reason.contains("texture.iron_layer_1="), reason);

        String nonLayer = "type=armor\nitems=minecraft:diamond_chestplate\ntexture.diamond=a\n";
        reason = CitRule.refusal(McPatcherProperties.parse(nonLayer));
        assertNotNull(reason);
        assertTrue(reason.contains("texture.diamond="), reason);

        String blank = "type=armor\nitems=minecraft:diamond_chestplate\ntexture.diamond_layer_1=\n";
        reason = CitRule.refusal(McPatcherProperties.parse(blank));
        assertNotNull(reason);
        assertTrue(reason.contains("texture.diamond_layer_1="), reason);
    }

    @Test
    void uppercasePngExtensionKeepsAuthorSpelling() {
        // Windows-authored packs ship .PNG sheets; the extension is
        // recognised case-insensitively and the derived layer sheets
        // keep the author's spelling instead of deriving dead paths
        // like diamond.PNG_layer_1.png.
        CitRule bare = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture=diamond.PNG\n");
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.PNG",
                CitArmorTextures.textureFor(bare, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_2.PNG",
                CitArmorTextures.textureFor(bare, CitArmorTextures.LAYER_LEGGINGS, false));

        CitRule layered = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture=diamond_layer_1.PNG\n");
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_1.PNG",
                CitArmorTextures.textureFor(layered, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/diamond_layer_2.PNG",
                CitArmorTextures.textureFor(layered, CitArmorTextures.LAYER_LEGGINGS, false));

        CitRule named = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture.diamond_layer_1=custom_top.PNG\n");
        assertEquals("minecraft:optifine/cit/armor/custom_top.PNG",
                CitArmorTextures.textureFor(named, CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void duplicateNamedSheetLastValueWins() {
        CitRule rule = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture.diamond_layer_1=first\ntexture.diamond_layer_1=second\n");
        assertEquals("minecraft:optifine/cit/armor/second.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
    }
}
