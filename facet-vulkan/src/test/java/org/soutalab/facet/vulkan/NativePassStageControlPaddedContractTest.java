package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativePassRegistry.PassStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Name whitespace is ASCII: a control-padded pass stage name is invalid
 * like an em-space pad already is, instead of landing as canonical
 * because {@code String.trim} removed the pad.
 */
class NativePassStageControlPaddedContractTest {

    @Test
    void controlPaddedStageNamesRefuse() {
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("\u001cBEFORE_PRESENT"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("BEFORE_PRESENT\u001d"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("\u0001after_terrain_solid\u0001"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse(" \u001cAFTER_SHADOW "));
    }

    @Test
    void unicodePaddedStageNamesStillRefuse() {
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("\u2003BEFORE_PRESENT"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("BEFORE_PRESENT\u2003"));
    }

    @Test
    void canonicalAsciiPaddedAndInvalidAreUnchanged() {
        assertEquals(PassStage.BEFORE_PRESENT, PassStage.parse("BEFORE_PRESENT"));
        assertEquals(PassStage.AFTER_SHADOW, PassStage.parse("after_shadow"));
        assertEquals(PassStage.AFTER_TERRAIN_SOLID, PassStage.parse(" After_Terrain_Solid "));
        assertEquals(PassStage.AFTER_TERRAIN_TRANSLUCENT,
                PassStage.parse("\t\n\u000bAFTER_TERRAIN_TRANSLUCENT\u000c\r"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("NOT_A_STAGE"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse(""));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("   "));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse(null));
    }
}
