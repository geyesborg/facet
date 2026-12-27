package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/**
 * The in-place line-break scan keeps the compiled {@code \R} split ruling
 * exactly: CRLF is one break, every other Unicode line break is its own
 * break, and empty lines (leading, repeated, trailing) are all kept.
 * Rows here cover the adjacencies the pattern contract test does not:
 * CR before CR, LF before CR, mixed break kinds back to back, and
 * characters that merely look break-like.
 */
class CompatShaderTransformerLineBreakScanContractTest {

    @Test
    void crlfIsOneBreakButOtherAdjacenciesAreTwo() {
        assertArrayEquals(new String[] {"a", "", "b"}, CompatShaderTransformer.splitLines("a\r\rb"));
        assertArrayEquals(new String[] {"a", "", "b"}, CompatShaderTransformer.splitLines("a\n\rb"));
        assertArrayEquals(new String[] {"a", "", "b"}, CompatShaderTransformer.splitLines("a\r\n\r\nb"));
        assertArrayEquals(new String[] {"a", "", "", "b"},
            CompatShaderTransformer.splitLines("a\r\n\n\rb"));
        assertArrayEquals(new String[] {"", ""}, CompatShaderTransformer.splitLines("\r\n"));
        assertArrayEquals(new String[] {"", "", ""}, CompatShaderTransformer.splitLines("\n\r"));
    }

    @Test
    void everyBreakKindSplitsBackToBack() {
        assertArrayEquals(
            new String[] {"a", "", "", "", "", "", "", "b"},
            CompatShaderTransformer.splitLines("a\n\u000b\u000c\r\u0085\u2028\u2029b"));
        assertArrayEquals(new String[] {"", "x", ""},
            CompatShaderTransformer.splitLines("\u2028x\u0085"));
    }

    @Test
    void lookalikesStayInsideTheLine() {
        // Tab, NUL, NBSP, em space, zero-width space and a surrogate pair
        // are not line breaks.
        assertArrayEquals(
            new String[] {"a\tb\u0000c\u00a0d\u2003e\u200bf\ud83d\ude00g"},
            CompatShaderTransformer.splitLines("a\tb\u0000c\u00a0d\u2003e\u200bf\ud83d\ude00g"));
        assertArrayEquals(new String[] {"void main() {}"},
            CompatShaderTransformer.splitLines("void main() {}"));
    }
}
