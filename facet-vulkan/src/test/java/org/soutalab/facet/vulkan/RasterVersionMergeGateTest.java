package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The merge predicates' raster-version gate, checked without a device.
 * <p>
 * The fast merge ({@code facet$groupMaterialMatches}) and the slow predicate in
 * {@code submitImmediateBatchBody} used to re-read the raster ledger on every offered batch:
 * the scissor comparison, and {@code facet$blendColorOrStencilMoved()} with its stencil capture,
 * depth-range and polygon-offset reads. Every input those comparisons read is owned by
 * {@link NativeRasterState#version()} - the invariant the GUI group-open capture cache already
 * relies on - so while the live version still equals the version the open group captured under,
 * none of them can have moved and the comparisons are skipped.
 * <p>
 * What these tests can prove: the gate's table, including the unknown-version case. They prove
 * nothing about a frame - the versions here are literals, and a green test is not evidence that
 * any batch merged faster.
 */
class RasterVersionMergeGateTest {

    @Test
    void anEqualVersionMeansNoRasterTermMoved() {
        assertFalse(Lane2ImmediateRecorder.facet$rasterMoved(7L, 7L),
                "the group's capture version is still live, so the raster terms are unchanged");
        assertFalse(Lane2ImmediateRecorder.facet$rasterMoved(0L, 0L),
                "version 0 is the ledger's initial version, a real capture version");
    }

    @Test
    void aBumpedVersionKeepsTheComparisons() {
        assertTrue(Lane2ImmediateRecorder.facet$rasterMoved(7L, 8L),
                "a raster write since the group opened may have moved a term, so compare");
        assertTrue(Lane2ImmediateRecorder.facet$rasterMoved(8L, 7L),
                "any inequality keeps the comparisons, not only a forward bump");
    }

    @Test
    void anUnknownCaptureVersionKeepsTheComparisons() {
        // The fast-path row install carries no raster version: its groups must compare as before.
        assertTrue(Lane2ImmediateRecorder.facet$rasterMoved(-1L, 0L),
                "an unknown capture version cannot clear the group");
        assertTrue(Lane2ImmediateRecorder.facet$rasterMoved(-1L, -1L),
                "and two unknowns are not an equality the gate may trust");
    }
}
