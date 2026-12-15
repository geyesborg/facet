package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.states.BlendState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.PipelineStateKey;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * GL's initial blend function is ONE, ZERO for both the RGB and the alpha pair (#1822). Every
 * seat that holds the blend function must start there, because before the game's first
 * blend-function write each one answers for it: the GLSM {@link BlendState} answers the GLSM
 * queries, the {@link DirectGlStateTracker} answers the Lane 3 queries, the
 * {@link RenderStateTable} carries the single-table cutover, and {@link NativeRasterState}
 * answers the capture entrance's GL_BLEND_SRC_RGB family, seeds the excursion tracker and
 * feeds Lane 2's pipeline key. The raster seat used to start at SRC_ALPHA,
 * ONE_MINUS_SRC_ALPHA / ONE, ONE_MINUS_SRC_ALPHA, so it disagreed with the other three and
 * with GL until the first write.
 * <p>
 * Every seat here is a fresh instance; no process-wide holder is read or written.
 */
final class BlendInitialSeatAgreementContractTest {

    private static final int[] GL_INITIAL = {1, 0, 1, 0}; // GL_ONE, GL_ZERO, GL_ONE, GL_ZERO

    @Test
    void everyFreshBlendSeatStartsAtGlsInitialFunction() {
        NativeRasterState raster = new NativeRasterState();
        assertArrayEquals(GL_INITIAL, new int[] {raster.blendSrcRgb(), raster.blendDstRgb(),
                raster.blendSrcAlpha(), raster.blendDstAlpha()}, "NativeRasterState");

        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        assertArrayEquals(GL_INITIAL, new int[] {tracker.getInteger(0x80C9), tracker.getInteger(0x80C8),
                tracker.getInteger(0x80CB), tracker.getInteger(0x80CA)}, "DirectGlStateTracker");

        BlendState glsm = new BlendState();
        assertArrayEquals(GL_INITIAL, new int[] {glsm.getSrcRgb(), glsm.getDstRgb(),
                glsm.getSrcAlpha(), glsm.getDstAlpha()}, "GLSM BlendState");

        RenderStateTable table = new RenderStateTable();
        assertArrayEquals(GL_INITIAL, new int[] {table.blendSrcRgb(), table.blendDstRgb(),
                table.blendSrcAlpha(), table.blendDstAlpha()}, "RenderStateTable");
    }

    /**
     * A draw that enables blending before any blend-function write must get GL's initial
     * function - a plain write - not an alpha blend nobody asked for.
     */
    @Test
    void enablingBlendBeforeAnyFunctionWriteDrawsGlsInitialFunction() {
        Lane2ImmediateState untouched = new Lane2ImmediateState();
        untouched.blendEnabled(true);

        Lane2ImmediateState explicit = new Lane2ImmediateState();
        explicit.blendEnabled(true);
        explicit.blendFunc(1, 0, 1, 0);

        assertFalse(untouched.blendMixes(), "GL's initial ONE, ZERO mixes nothing");
        PipelineStateKey key = PipelineStateKey.of(untouched, 42);
        assertArrayEquals(GL_INITIAL, new int[] {key.blendSrcRgb(), key.blendDstRgb(),
                key.blendSrcAlpha(), key.blendDstAlpha()}, "the pipeline key's factors");
        assertEquals(explicit.pipelineKey(42), untouched.pipelineKey(42),
                "an untouched blend function selects the same pipeline as an explicit glBlendFunc(ONE, ZERO)");
    }
}
