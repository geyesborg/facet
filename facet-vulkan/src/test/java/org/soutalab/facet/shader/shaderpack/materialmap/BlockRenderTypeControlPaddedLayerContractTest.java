package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A control-padded {@code layer.<type>} name in block.properties
 * ({@code layer.\u001csolid}) is not the canonical render type:
 * properties whitespace is ASCII, so it misses like an em-space
 * pad instead of landing through {@code String.trim}.
 */
class BlockRenderTypeControlPaddedLayerContractTest {

    @Test
    void controlPaddedNamesMiss() {
        assertEquals(Optional.empty(),
                BlockRenderType.fromString("\u001csolid"));
        assertEquals(Optional.empty(),
                BlockRenderType.fromString("cutout\u001d"));
        assertEquals(Optional.empty(),
                BlockRenderType.fromString("\u0001translucent"));
        assertEquals(Optional.empty(),
                BlockRenderType.fromString("\u001fcutout_mipped\u001f"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("solid"));
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("SOLID"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("Cutout"));
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString(" solid "));
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("\tsolid\r\n"));
        assertEquals(Optional.empty(),
                BlockRenderType.fromString("\u2003solid"));
        assertEquals(Optional.empty(),
                BlockRenderType.fromString("solidx"));
        assertEquals(Optional.empty(), BlockRenderType.fromString(""));
        assertEquals(Optional.empty(), BlockRenderType.fromString(null));
    }
}
