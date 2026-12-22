package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Token whitespace is ASCII: a control-padded staged runId keeps its pad
 * in the probe file name like an em-space pad already does, instead of
 * landing as the canonical name because {@code String.trim} removed it.
 */
class FontGlyphProbeRunIdControlPaddedContractTest {

    @Test
    void controlPaddedRunIdsKeepTheirPad() {
        assertEquals("font-glyph-probe-\u001cleg1.tsv",
                FontGlyphProbe.outputFileName("\u001cleg1", 123L));
        assertEquals("font-glyph-probe-leg1\u001d.tsv",
                FontGlyphProbe.outputFileName("leg1\u001d", 123L));
        assertEquals("font-glyph-probe-\u0001leg1\u0001.tsv",
                FontGlyphProbe.outputFileName(" \u0001leg1\u0001 ", 123L));
        // A control-only runId is a staged id, not a blank one.
        assertEquals("font-glyph-probe-\u001c.tsv",
                FontGlyphProbe.outputFileName("\u001c", 123L));
    }

    @Test
    void unicodePaddedRunIdsStillKeepTheirPad() {
        assertEquals("font-glyph-probe-\u2003leg1.tsv",
                FontGlyphProbe.outputFileName("\u2003leg1", 123L));
        assertEquals("font-glyph-probe-leg1\u2003.tsv",
                FontGlyphProbe.outputFileName("leg1\u2003", 123L));
    }

    @Test
    void canonicalAsciiPaddedAndBlankAreUnchanged() {
        assertEquals("font-glyph-probe-leg1.tsv",
                FontGlyphProbe.outputFileName("leg1", 123L));
        assertEquals("font-glyph-probe-leg1.tsv",
                FontGlyphProbe.outputFileName(" leg1 ", 123L));
        assertEquals("font-glyph-probe-leg1.tsv",
                FontGlyphProbe.outputFileName("\t\n\u000bleg1\u000c\r", 123L));
        assertEquals("font-glyph-probe-123.tsv",
                FontGlyphProbe.outputFileName(null, 123L));
        assertEquals("font-glyph-probe-123.tsv",
                FontGlyphProbe.outputFileName("", 123L));
        assertEquals("font-glyph-probe-123.tsv",
                FontGlyphProbe.outputFileName("  ", 123L));
    }
}
