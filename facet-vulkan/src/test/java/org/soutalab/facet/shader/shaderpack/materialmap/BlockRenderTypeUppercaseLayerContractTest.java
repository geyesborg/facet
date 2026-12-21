package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A {@code layer.<type>} name in block.properties written in any case
 * ({@code layer.SOLID}, {@code layer.Cutout}) is that render type, not
 * an invalid line that drops the override.
 */
class BlockRenderTypeUppercaseLayerContractTest {

    @Test
    void uppercaseNamesMeanTheRenderType() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("SOLID"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("Cutout"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                BlockRenderType.fromString("CUTOUT_MIPPED"));
        assertEquals(Optional.of(BlockRenderType.TRANSLUCENT),
                BlockRenderType.fromString("Translucent"));
    }

    @Test
    void paddedNamesMeanTheRenderType() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString(" solid "));
    }

    @Test
    void lowercaseAndGarbageAreUnchanged() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("solid"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                BlockRenderType.fromString("cutout_mipped"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("solidx"));
        assertEquals(Optional.empty(), BlockRenderType.fromString(""));
        assertEquals(Optional.empty(), BlockRenderType.fromString(null));
    }
}
