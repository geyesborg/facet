package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Probe whitespace is ASCII: a control-padded
 * {@code facet.debug.cutoutSuppress} / {@code facet.debug.cutoutFragDiag}
 * value misses like an em-space pad already does, instead of landing as
 * the canonical value because {@code String.trim} removed the pad.
 */
class CutoutStreamCensusControlPaddedValueContractTest {

    @Test
    void controlPaddedSuppressValuesMiss() {
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("\u001caxis"));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("general\u001d"));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("\u0001axis"));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("\u007fgeneral"));
    }

    @Test
    void controlPaddedFragDiagValuesMiss() {
        assertEquals("", CutoutStreamCensus.fragDiagMode("\u001cnofetch"));
        assertEquals("", CutoutStreamCensus.fragDiagMode("earlyz\u001d"));
        assertEquals("", CutoutStreamCensus.fragDiagMode("\u0001earlyz"));
    }

    @Test
    void unicodePaddedValuesStillMiss() {
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("\u2003axis"));
        assertEquals("", CutoutStreamCensus.fragDiagMode("nofetch\u2003"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertEquals(CutoutStreamCensus.STREAM_AXIS,
                CutoutStreamCensus.streamIndexToSuppress("axis"));
        assertEquals(CutoutStreamCensus.STREAM_GENERAL,
                CutoutStreamCensus.streamIndexToSuppress(" GENERAL "));
        assertEquals(CutoutStreamCensus.STREAM_AXIS,
                CutoutStreamCensus.streamIndexToSuppress("\taxis\n"));
        assertEquals("nofetch", CutoutStreamCensus.fragDiagMode("nofetch"));
        assertEquals("earlyz", CutoutStreamCensus.fragDiagMode(" EARLYZ "));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress("both"));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress(""));
        assertEquals(-1, CutoutStreamCensus.streamIndexToSuppress(null));
        assertEquals("", CutoutStreamCensus.fragDiagMode("both"));
        assertEquals("", CutoutStreamCensus.fragDiagMode(""));
        assertEquals("", CutoutStreamCensus.fragDiagMode(null));
    }
}
