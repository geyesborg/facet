package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMDepthStencilAlpha;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: Lane2 never honoured glDepthRange - every viewport it issued hardcoded
 * minDepth 0 / maxDepth 1 and nothing on the Lane 2 side held the range, so a
 * batch drawn under glDepthRange(0, 0.1) wrote the full depth range. These cases
 * pin the seats the fix stands on: the raster ledger's GL initial value, its
 * [0,1] clamp (reversed ranges kept, NaN to the end's initial value) and version
 * rule, the executor mirror every scalar route passes (including the GLSM setter's
 * cache-hit path and glDepthRangeIndexed index 0), the ungated merge-split term,
 * and the batch-state equivalence and group defaults the issuers key on.
 */
class Lane2DepthRangeContractTest {

    private static final DirectGlExecutor EXECUTOR = DirectGlExecutor.EXECUTOR;

    @BeforeEach
    void clearFlushHook() {
        // A neighbouring test may have left a flush hook on the shared ledger.
        NativeRasterState.current().beforeChange(null);
    }

    @AfterEach
    void restoreGlInitialRange() {
        // Through the GLSM setter, so its cache, the Lane 3 tracker and the ledger all return to [0,1].
        GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0);
        NativeRasterState.current().depthRange(0.0, 1.0);
    }

    @Test
    void ledgerStartsAtGlInitialRange() {
        NativeRasterState fresh = new NativeRasterState();
        assertEquals(0.0f, fresh.depthRangeNear());
        assertEquals(1.0f, fresh.depthRangeFar());
    }

    @Test
    void ledgerClampsEachEndToTheUnitInterval() {
        NativeRasterState raster = new NativeRasterState();
        raster.depthRange(0.25, 0.75);
        assertEquals(0.25f, raster.depthRangeNear());
        assertEquals(0.75f, raster.depthRangeFar());

        raster.depthRange(-0.5, 1.5);
        assertEquals(0.0f, raster.depthRangeNear(), "a near below 0 clamps to 0, as GL does");
        assertEquals(1.0f, raster.depthRangeFar(), "a far above 1 clamps to 1, as GL does");

        raster.depthRange(2.0, -3.0);
        assertEquals(1.0f, raster.depthRangeNear(), "each end clamps on its own");
        assertEquals(0.0f, raster.depthRangeFar());
    }

    @Test
    void reversedRangeIsKeptAsGiven() {
        NativeRasterState raster = new NativeRasterState();
        raster.depthRange(0.8, 0.2);
        assertEquals(0.8f, raster.depthRangeNear(), "near > far is legal GL; no reordering");
        assertEquals(0.2f, raster.depthRangeFar());
    }

    @Test
    void nanEndTakesItsGlInitialValue() {
        NativeRasterState raster = new NativeRasterState();
        raster.depthRange(0.3, 0.6);
        raster.depthRange(Double.NaN, 0.6);
        assertEquals(0.0f, raster.depthRangeNear(), "a NaN near takes 0, never reaching the viewport");
        assertEquals(0.6f, raster.depthRangeFar());

        raster.depthRange(0.3, Double.NaN);
        assertEquals(0.3f, raster.depthRangeNear());
        assertEquals(1.0f, raster.depthRangeFar(), "a NaN far takes 1, never reaching the viewport");

        assertEquals(0.0f, NativeRasterState.clampDepthRangeEnd(Double.NaN, 0.0f));
        assertEquals(1.0f, NativeRasterState.clampDepthRangeEnd(Double.NaN, 1.0f));
        assertEquals(Float.floatToIntBits(0.0f),
                Float.floatToIntBits(NativeRasterState.clampDepthRangeEnd(-0.0, 1.0f)),
                "-0.0 clamps to +0.0, so it never reads as a different range");
    }

    @Test
    void versionMovesOnlyOnAnActualChange() {
        NativeRasterState raster = new NativeRasterState();
        long initial = raster.version();
        raster.depthRange(0.0, 1.0);
        assertEquals(initial, raster.version(), "the initial range is not a change");
        raster.depthRange(-1.0, 7.0);
        assertEquals(initial, raster.version(), "a write that clamps to the held range is not a change");

        raster.depthRange(0.0, 0.1);
        long moved = raster.version();
        assertTrue(moved > initial, "a moved range bumps the capture version");
        raster.depthRange(0.0, 0.1);
        assertEquals(moved, raster.version(), "an unchanged range is not a state change");
    }

    @Test
    void executorMirrorsIntoTheLedger() {
        EXECUTOR.depthRange(0.0, 0.1);
        NativeRasterState raster = NativeRasterState.current();
        assertEquals(0.0f, raster.depthRangeNear());
        assertEquals(0.1f, raster.depthRangeFar());

        EXECUTOR.depthRange(-2.0, 0.5);
        assertEquals(0.0f, raster.depthRangeNear(), "the attrib/restore routes' raw values clamp in the ledger");
        assertEquals(0.5f, raster.depthRangeFar());
    }

    @Test
    void glsmSetterReachesTheLedgerEvenOnItsCacheHit() {
        // The raw route: FacetGllessHint.glDepthRange/glDepthRangef -> this setter -> executor.
        GLSMDepthStencilAlpha.glDepthRange(0.2, 0.4);
        NativeRasterState raster = NativeRasterState.current();
        assertEquals(0.2f, raster.depthRangeNear());
        assertEquals(0.4f, raster.depthRangeFar());

        // Desynchronise the ledger behind the GLSM cache's back, then repeat the cached value:
        // the setter's cache gates only the uncaptured-state flush, never the executor call.
        raster.depthRange(0.5, 0.5);
        GLSMDepthStencilAlpha.glDepthRange(0.2, 0.4);
        assertEquals(0.2f, raster.depthRangeNear(), "a GLSM cache hit still reaches the ledger");
        assertEquals(0.4f, raster.depthRangeFar());
    }

    @Test
    void indexedRangeZeroTakesTheScalarSeat() {
        NativeRasterState raster = NativeRasterState.current();
        DirectGlCaptureEntry.depthRangeIndexed(0, 0.1, 0.9);
        assertEquals(0.1f, raster.depthRangeNear());
        assertEquals(0.9f, raster.depthRangeFar());

        DirectGlCaptureEntry.depthRangeIndexed(1, 0.3, 0.4);
        assertEquals(0.1f, raster.depthRangeNear(), "a non-zero index does not touch the scalar range");
        assertEquals(0.9f, raster.depthRangeFar());
    }

    @Test
    void anyMovedRangeSplitsTheOpenGroup() throws Exception {
        NativeRasterState raster = new NativeRasterState();
        Lane2ImmediateRecorder recorder = recorderOver(raster);
        recorder.currentGroupDepthRangeNear = 0.0f;
        recorder.currentGroupDepthRangeFar = 1.0f;
        assertFalse(recorder.facet$depthRangeMoved(), "the capture matches the ledger");
        assertFalse(recorder.facet$blendColorOrStencilMoved());

        raster.depthRange(0.0, 0.1);
        assertTrue(recorder.facet$depthRangeMoved(), "a moved far end splits");
        assertTrue(recorder.facet$blendColorOrStencilMoved(),
                "the combined merge term carries the depth range, with no factor or enable gate");

        recorder.currentGroupDepthRangeFar = 0.1f;
        assertFalse(recorder.facet$depthRangeMoved());
        raster.depthRange(0.05, 0.1);
        assertTrue(recorder.facet$depthRangeMoved(), "a moved near end splits");
    }

    @Test
    void batchStateEquivalenceDiscriminatesDepthRange() {
        ImmediateGroup a = group();
        ImmediateGroup b = group();
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "identical command state shares a batch state key");

        b.depthRangeFar = 0.1f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "a depth-range-only change must not share the key bindState issues from");
        b.depthRangeFar = 1.0f;
        b.depthRangeNear = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b));
    }

    @Test
    void groupsStartAtTheGlInitialRange() {
        ImmediateGroup group = group();
        assertEquals(0.0f, group.depthRangeNear, "a never-captured group draws under GL's initial near");
        assertEquals(1.0f, group.depthRangeFar, "a never-captured group draws under GL's initial far");
    }

    private static Lane2ImmediateRecorder recorderOver(NativeRasterState raster) throws Exception {
        // No device: an unconstructed recorder wired with only the fields the predicates read.
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        Field rasterState = Lane2ImmediateRecorder.class.getDeclaredField("rasterState");
        rasterState.setAccessible(true);
        rasterState.set(recorder, raster);
        recorder.currentGroupStencil = Lane2StencilState.DISABLED;
        return recorder;
    }

    private static ImmediateGroup group() {
        return ImmediateGroup.obtain(null, new float[16], new float[16],
                VulkanImmediateFormats.POSITION_COLOR, 0, 0L, new int[16], 0L);
    }
}
