package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * A bare {@code texture=} naming an overlay sheet
 * ({@code leather_layer_1_overlay}) resolves like the plain
 * {@code _layer_N} form: verbatim for its seat, layer digit swapped
 * for the sibling, overlay segment dropped for the plain seat -
 * never a doubled {@code _overlay_layer_N_overlay} dead name.
 */
class CitArmorOverlaySheetContractTest {

    private static final String SOURCE = "assets/minecraft/optifine/cit/armor/leather.properties";

    private static CitRule rule(String texture) {
        String text = "type=armor\nitems=minecraft:leather_chestplate\ntexture=" + texture + "\n";
        assertNull(CitRule.refusal(McPatcherProperties.parse(text)), text);
        return CitRule.parse(McPatcherProperties.parse(text), SOURCE);
    }

    @Test
    void authoredOverlaySheetResolvesPerSeat() {
        CitRule rule = rule("leather_layer_1_overlay");
        assertEquals("minecraft:optifine/cit/armor/leather_layer_1_overlay.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, true));
        assertEquals("minecraft:optifine/cit/armor/leather_layer_2_overlay.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, true));
        assertEquals("minecraft:optifine/cit/armor/leather_layer_1.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/leather_layer_2.png",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, false));
    }

    @Test
    void authoredOverlaySpellingAndExtensionAreKept() {
        CitRule rule = rule("leather_LAYER_2_OVERLAY.PNG");
        assertEquals("minecraft:optifine/cit/armor/leather_LAYER_1_OVERLAY.PNG",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, true));
        assertEquals("minecraft:optifine/cit/armor/leather_LAYER_2_OVERLAY.PNG",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_LEGGINGS, true));
        assertEquals("minecraft:optifine/cit/armor/leather_LAYER_1.PNG",
                CitArmorTextures.textureFor(rule, CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void plainAndNonLayerNamesAreUnchanged() {
        CitRule plain = rule("leather");
        assertEquals("minecraft:optifine/cit/armor/leather_layer_1_overlay.png",
                CitArmorTextures.textureFor(plain, CitArmorTextures.LAYER_MAIN, true));
        CitRule stem = rule("trim_overlay");
        assertEquals("minecraft:optifine/cit/armor/trim_overlay_layer_1.png",
                CitArmorTextures.textureFor(stem, CitArmorTextures.LAYER_MAIN, false));
        assertEquals("minecraft:optifine/cit/armor/trim_overlay_layer_1_overlay.png",
                CitArmorTextures.textureFor(stem, CitArmorTextures.LAYER_MAIN, true));
    }
}
