package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The derived armor sheet path is built once in a sized builder
 * with the overlay/layer suffixes scanned by bounds, instead of
 * copying the whole base to test the suffix before {@code _overlay},
 * cutting the authored overlay and stripped base out as substrings,
 * and re-copying the path for the layer suffix, the overlay segment
 * and the extension on every armor layer ask. Rulings unchanged:
 * the author's {@code _LAYER_}/{@code _OVERLAY}/{@code .PNG}
 * spellings are kept, a bare {@code _overlay} stem derives
 * {@code _layer_N} after it, and the digit swap replaces only the
 * last character.
 */
class CitArmorPathBuildContractTest {

    private static final String SOURCE =
            "assets/minecraft/optifine/cit/armor/diamond.properties";
    private static final String DIR = "minecraft:optifine/cit/armor/";

    private static CitRule rule(String texture, Map<String, String> layers) {
        return new CitRule(CitRule.Type.ARMOR,
                List.of("minecraft:diamond_chestplate"), texture, layers,
                null, 0, 0, false, null, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                Map.of(), 0, SOURCE);
    }

    @Test
    void plainLayerAndOverlayFormsAreUnchanged() {
        CitRule plain = rule("diamond", null);
        assertEquals(DIR + "diamond_layer_1.png",
                CitArmorTextures.textureFor(plain, CitArmorTextures.LAYER_MAIN, false));
        assertEquals(DIR + "diamond_layer_2_overlay.png",
                CitArmorTextures.textureFor(plain, CitArmorTextures.LAYER_LEGGINGS, true));
        CitRule layered = rule("diamond_layer_1", null);
        assertEquals(DIR + "diamond_layer_2.png",
                CitArmorTextures.textureFor(layered, CitArmorTextures.LAYER_LEGGINGS, false));
        assertEquals(DIR + "diamond_layer_1_overlay.png",
                CitArmorTextures.textureFor(layered, CitArmorTextures.LAYER_MAIN, true));
        // A layer digit other than 1/2 is a stem, not a suffix.
        CitRule otherDigit = rule("diamond_layer_3", null);
        assertEquals(DIR + "diamond_layer_3_layer_1.png",
                CitArmorTextures.textureFor(otherDigit, CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void authoredSpellingsAreKeptByRegion() {
        CitRule upper = rule("leather_LAYER_2_OVERLAY.PNG", null);
        assertEquals(DIR + "leather_LAYER_1_OVERLAY.PNG",
                CitArmorTextures.textureFor(upper, CitArmorTextures.LAYER_MAIN, true));
        assertEquals(DIR + "leather_LAYER_2.PNG",
                CitArmorTextures.textureFor(upper, CitArmorTextures.LAYER_LEGGINGS, false));
        CitRule mixed = rule("leather_Layer_1_Overlay.PnG", null);
        assertEquals(DIR + "leather_Layer_2_Overlay.PnG",
                CitArmorTextures.textureFor(mixed, CitArmorTextures.LAYER_LEGGINGS, true));
        assertEquals(DIR + "leather_Layer_1.PnG",
                CitArmorTextures.textureFor(mixed, CitArmorTextures.LAYER_MAIN, false));
        // Uppercase layer suffix without an authored overlay still
        // derives the uppercase overlay segment.
        CitRule upperLayer = rule("leather_LAYER_1", null);
        assertEquals(DIR + "leather_LAYER_2_OVERLAY.png",
                CitArmorTextures.textureFor(upperLayer, CitArmorTextures.LAYER_LEGGINGS, true));
    }

    @Test
    void bareOverlayStemAndShortNamesAreUnchanged() {
        CitRule stem = rule("trim_overlay", null);
        assertEquals(DIR + "trim_overlay_layer_1.png",
                CitArmorTextures.textureFor(stem, CitArmorTextures.LAYER_MAIN, false));
        assertEquals(DIR + "trim_overlay_layer_2_overlay.png",
                CitArmorTextures.textureFor(stem, CitArmorTextures.LAYER_LEGGINGS, true));
        // Exactly the overlay word: no stem before it, so it is a stem.
        CitRule bare = rule("_overlay", null);
        assertEquals(DIR + "_overlay_layer_1.png",
                CitArmorTextures.textureFor(bare, CitArmorTextures.LAYER_MAIN, false));
        CitRule tiny = rule("a", null);
        assertEquals(DIR + "a_layer_1_overlay.png",
                CitArmorTextures.textureFor(tiny, CitArmorTextures.LAYER_MAIN, true));
        assertNull(CitArmorTextures.textureFor(rule(null, null),
                CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void namedSheetExtensionIsAppendedWithoutRecopy() {
        assertEquals(DIR + "diamond_layer_1.PNG",
                CitArmorTextures.textureFor(
                        rule(null, Map.of("diamond_layer_1", " diamond_layer_1.PNG ")),
                        CitArmorTextures.LAYER_MAIN, false));
        assertEquals(DIR + "diamond_layer_1.png",
                CitArmorTextures.textureFor(
                        rule(null, Map.of("diamond_layer_1", "diamond_layer_1")),
                        CitArmorTextures.LAYER_MAIN, false));
    }
}
