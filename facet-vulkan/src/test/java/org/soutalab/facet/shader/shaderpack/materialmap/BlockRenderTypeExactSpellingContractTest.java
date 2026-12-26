package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Exact canonical {@code layer.<type>} spellings resolve directly;
 * mixed-case, ASCII-padded and garbage spellings keep the general
 * trimmed lower-casing recognition unchanged.
 */
class BlockRenderTypeExactSpellingContractTest {

    @Test
    void exactUpperAndLowerSpellingsMeanTheRenderType() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("SOLID"));
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("solid"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("CUTOUT"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("cutout"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                BlockRenderType.fromString("CUTOUT_MIPPED"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                BlockRenderType.fromString("cutout_mipped"));
        assertEquals(Optional.of(BlockRenderType.TRANSLUCENT),
                BlockRenderType.fromString("TRANSLUCENT"));
        assertEquals(Optional.of(BlockRenderType.TRANSLUCENT),
                BlockRenderType.fromString("translucent"));
    }

    @Test
    void mixedCaseAndPaddedSpellingsAreUnchanged() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("Solid"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("CutOut"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                BlockRenderType.fromString("Cutout_Mipped"));
        assertEquals(Optional.of(BlockRenderType.TRANSLUCENT),
                BlockRenderType.fromString("Translucent"));
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString(" SOLID "));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("\tcutout\r\n"));
    }

    @Test
    void garbageAndLookalikesStillMiss() {
        assertEquals(Optional.empty(), BlockRenderType.fromString("solidx"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("cutout-mipped"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("cutout mipped"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("\u017folid"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("\u2003solid"));
        assertEquals(Optional.empty(), BlockRenderType.fromString(""));
        assertEquals(Optional.empty(), BlockRenderType.fromString("   "));
        assertEquals(Optional.empty(), BlockRenderType.fromString(null));
    }
}
