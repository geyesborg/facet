package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A control pad surviving the properties layer in an armor
 * {@code texture=} / named layer-sheet value must stay in the name
 * and miss, like an em-space pad, instead of {@code String.trim} /
 * {@code isBlank} landing it as the canonical sheet (or reading a
 * control-only value as absent). ASCII whitespace padding
 * (space/tab/VT/FF) is unchanged.
 */
class CitArmorControlPaddedTextureContractTest {

    private static final String SOURCE =
            "assets/minecraft/optifine/cit/armor/diamond.properties";
    private static final String CANONICAL =
            "minecraft:optifine/cit/armor/diamond_layer_1.png";

    private static CitRule rule(String texture, Map<String, String> layers) {
        return new CitRule(CitRule.Type.ARMOR,
                List.of("minecraft:diamond_chestplate"), texture, layers,
                null, 0, 0, false, null, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                Map.of(), 0, SOURCE);
    }

    @Test
    void controlPaddedTextureMissesInsteadOfLandingCanonical() {
        assertNotEquals(CANONICAL, CitArmorTextures.textureFor(
                rule("\u001cdiamond", null), CitArmorTextures.LAYER_MAIN, false));
        assertNotEquals(CANONICAL, CitArmorTextures.textureFor(
                rule("diamond\u001d", null), CitArmorTextures.LAYER_MAIN, false));
        assertNotEquals(CANONICAL, CitArmorTextures.textureFor(
                rule("\u001cdiamond_layer_1", null), CitArmorTextures.LAYER_MAIN, false));
        assertNotEquals(CANONICAL, CitArmorTextures.textureFor(
                rule(null, Map.of("diamond_layer_1", "\u001cdiamond_layer_1")),
                CitArmorTextures.LAYER_MAIN, false));
        assertNotEquals(CANONICAL, CitArmorTextures.textureFor(
                rule(null, Map.of("diamond_layer_1", "diamond_layer_1\u001d")),
                CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void controlOrEmSpaceOnlyTextureIsNotAbsent() {
        assertNotNull( CitArmorTextures.textureFor(
                rule("\u001c", null), CitArmorTextures.LAYER_MAIN, false));
        assertNotNull( CitArmorTextures.textureFor(
                rule("\u2003", null), CitArmorTextures.LAYER_MAIN, false));
        assertNull(CitArmorTextures.textureFor(
                rule("   ", null), CitArmorTextures.LAYER_MAIN, false));
        assertNull(CitArmorTextures.textureFor(
                rule(null, null), CitArmorTextures.LAYER_MAIN, false));
    }

    @Test
    void asciiPaddedAndCanonicalNamesAreUnchanged() {
        for (String texture : new String[] {
                "diamond", " diamond ", "\tdiamond\t", "\u000Bdiamond\f"}) {
            assertEquals(CANONICAL, CitArmorTextures.textureFor(
                    rule(texture, null), CitArmorTextures.LAYER_MAIN, false), texture);
        }
        assertEquals(CANONICAL, CitArmorTextures.textureFor(
                rule(null, Map.of("diamond_layer_1", "\u000Bdiamond_layer_1\f")),
                CitArmorTextures.LAYER_MAIN, false));
    }
}
