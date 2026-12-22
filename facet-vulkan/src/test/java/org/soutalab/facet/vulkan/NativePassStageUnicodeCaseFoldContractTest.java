package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativePassRegistry.PassStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Stage names are ASCII: a Unicode case-fold spelling (long s, dotless i)
 * is an invalid stage like any mistyped name, instead of canonicalising
 * because {@code String.toUpperCase} folded it onto a real stage.
 */
class NativePassStageUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldStageNamesRefuse() {
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("after_\u017fhadow"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("after_terra\u0131n_solid"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("before_pre\u017fent"));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("AFTER_TERRAIN_TRAN\u017fLUCENT"));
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
