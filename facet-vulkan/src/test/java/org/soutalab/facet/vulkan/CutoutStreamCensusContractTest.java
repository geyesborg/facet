package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the q-facet-v040-2460 cutout stream census instrument. Executes
 * {@link CutoutStreamCensus} directly: the suppression property parses to exactly
 * one stream (or none), the window accumulators file issued and suppressed counts
 * on the stream they were noted for, and formatting a window resets every
 * accumulator so a later window never re-reads an earlier one's counts.
 */
final class CutoutStreamCensusContractTest {

    @Test
    void suppressionParsesToOneStreamOrNone() {
        assertEquals(CutoutStreamCensus.STREAM_AXIS, CutoutStreamCensus.streamIndexToSuppress("axis"));
        assertEquals(CutoutStreamCensus.STREAM_GENERAL, CutoutStreamCensus.streamIndexToSuppress("general"));
        assertEquals(CutoutStreamCensus.STREAM_AXIS, CutoutStreamCensus.streamIndexToSuppress(" AXIS "));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress(""));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress(null));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("both"));
    }

    @Test
    void windowFilesCountsPerStreamAndResets() {
        // Drain any counts a previous test in this JVM filed.
        CutoutStreamCensus.formatWindowAndReset("lit", 0, 0L, 0L);
        CutoutStreamCensus.noteGpuDraw(CutoutStreamCensus.STREAM_AXIS, false);
        CutoutStreamCensus.noteGpuDraw(CutoutStreamCensus.STREAM_AXIS, true);
        CutoutStreamCensus.noteGpuDraw(CutoutStreamCensus.STREAM_GENERAL, false);
        CutoutStreamCensus.noteCpuEmitted(10L, 20L, 1L, 2L);
        String line = CutoutStreamCensus.formatWindowAndReset("NO_DYNLIGHT", 0, 100L, 200L);
        assertTrue(line.contains("variant=NO_DYNLIGHT"), line);
        assertTrue(line.contains("residentAxisQuads=100"), line);
        assertTrue(line.contains("residentGeneralQuads=200"), line);
        assertTrue(line.contains("gpuDrawsAxis=1"), line);
        assertTrue(line.contains("gpuSuppressedAxis=1"), line);
        assertTrue(line.contains("gpuDrawsGeneral=1"), line);
        assertTrue(line.contains("gpuSuppressedGeneral=0"), line);
        assertTrue(line.contains("cpuEmittedAxisQuads=10"), line);
        assertTrue(line.contains("cpuEmittedGeneralQuads=20"), line);
        assertTrue(line.contains("cpuSuppressedAxisQuads=1"), line);
        assertTrue(line.contains("cpuSuppressedGeneralQuads=2"), line);
        String drained = CutoutStreamCensus.formatWindowAndReset("lit", 3, 0L, 0L);
        assertTrue(drained.contains("gpuDrawsAxis=0"), drained);
        assertTrue(drained.contains("cpuEmittedGeneralQuads=0"), drained);
        assertFalse(CutoutStreamCensus.suppresses(CutoutStreamCensus.STREAM_AXIS)
                && CutoutStreamCensus.suppresses(CutoutStreamCensus.STREAM_GENERAL));
    }
}
