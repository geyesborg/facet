package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMBlend;
import org.soutalab.facet.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Transformer-routed indexed blend calls at index 0 must write both blend seats,
 * exactly as the capture route's unindexed cases do: the GLSM seat (executor) and
 * the native raster seat (queries/snapshot). Writing only the native seat left
 * the executor on stale blend state (q-1171). Index &gt; 0 is recorded per buffer
 * in the executor but leaves the scalar buffer-0 seats (native raster and GLSM
 * cache) alone: this renderer has one scalar target.
 */
class FacetGllessHintIndexedBlendSeatTest {

    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int ONE = 1;
    private static final int ZERO = 0;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_REVERSE_SUBTRACT = 0x800B;

    @Test
    void indexedBlendFuncSeparateIndex0WritesBothSeats() {
        FacetGllessHint.glBlendFuncSeparateIndexed(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        NativeRasterState nativeSeat = NativeRasterState.current();
        assertEquals(SRC_ALPHA, nativeSeat.blendSrcRgb());
        assertEquals(ONE_MINUS_SRC_ALPHA, nativeSeat.blendDstRgb());
        assertEquals(ONE, nativeSeat.blendSrcAlpha());
        assertEquals(ZERO, nativeSeat.blendDstAlpha());
        assertEquals(SRC_ALPHA, GLSMBlend.getBlendState().getSrcRgb());
        assertEquals(ONE_MINUS_SRC_ALPHA, GLSMBlend.getBlendState().getDstRgb());
        assertEquals(ONE, GLSMBlend.getBlendState().getSrcAlpha());
        assertEquals(ZERO, GLSMBlend.getBlendState().getDstAlpha());
    }

    @Test
    void indexedBlendFuncIndex0WritesBothSeats() {
        FacetGllessHint.glBlendFuncIndexed(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        NativeRasterState nativeSeat = NativeRasterState.current();
        assertEquals(SRC_ALPHA, nativeSeat.blendSrcRgb());
        assertEquals(ONE_MINUS_SRC_ALPHA, nativeSeat.blendDstRgb());
        assertEquals(SRC_ALPHA, GLSMBlend.getBlendState().getSrcRgb());
        assertEquals(ONE_MINUS_SRC_ALPHA, GLSMBlend.getBlendState().getDstRgb());
    }

    @Test
    void indexedBlendEquationIndex0WritesBothSeats() {
        FacetGllessHint.glBlendEquationSeparateIndexed(0, FUNC_REVERSE_SUBTRACT, FUNC_ADD);
        NativeRasterState nativeSeat = NativeRasterState.current();
        assertEquals(FUNC_REVERSE_SUBTRACT, nativeSeat.blendEquationRgb());
        assertEquals(FUNC_ADD, nativeSeat.blendEquationAlpha());
        assertEquals(FUNC_REVERSE_SUBTRACT, GLSMBlend.getBlendState().getEquationRgb());
        assertEquals(FUNC_ADD, GLSMBlend.getBlendState().getEquationAlpha());
        FacetGllessHint.glBlendEquationIndexed(0, FUNC_ADD);
        assertEquals(FUNC_ADD, nativeSeat.blendEquationRgb());
        assertEquals(FUNC_ADD, GLSMBlend.getBlendState().getEquationRgb());
    }

    @Test
    void indexedBlendBeyondIndex0IsNoOp() {
        FacetGllessHint.glBlendFuncSeparateIndexed(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        FacetGllessHint.glBlendFuncSeparateIndexed(1, ONE, ONE, ONE, ONE);
        FacetGllessHint.glBlendFuncIndexed(2, ONE, ONE);
        FacetGllessHint.glBlendEquationIndexed(1, FUNC_REVERSE_SUBTRACT);
        NativeRasterState nativeSeat = NativeRasterState.current();
        assertEquals(SRC_ALPHA, nativeSeat.blendSrcRgb());
        assertEquals(SRC_ALPHA, GLSMBlend.getBlendState().getSrcRgb());
    }
}
