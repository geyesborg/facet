package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The line split every transformed shader goes through (precision-guard
 * strip plus preprocessor separation) keeps the {@code \R} ruling: every
 * Unicode line break splits, CRLF is one break, and a trailing break
 * keeps its final empty line.
 */
class CompatShaderTransformerLineBreakPatternContractTest {

    @Test
    void everyUnicodeLineBreakSplitsAndCrlfIsOneBreak() {
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\nb"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\r\nb"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\rb"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\u000bb"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\u000cb"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\u0085b"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\u2028b"));
        assertArrayEquals(new String[] {"a", "b"}, CompatShaderTransformer.splitLines("a\u2029b"));
        // A tab or a Unicode space is not a line break.
        assertArrayEquals(new String[] {"a\tb\u2003c"}, CompatShaderTransformer.splitLines("a\tb\u2003c"));
    }

    @Test
    void trailingAndRepeatedBreaksKeepTheirEmptyLines() {
        assertArrayEquals(new String[] {""}, CompatShaderTransformer.splitLines(""));
        assertArrayEquals(new String[] {"a"}, CompatShaderTransformer.splitLines("a"));
        assertArrayEquals(new String[] {"a", ""}, CompatShaderTransformer.splitLines("a\n"));
        assertArrayEquals(new String[] {"a", ""}, CompatShaderTransformer.splitLines("a\r\n"));
        assertArrayEquals(new String[] {"", "a"}, CompatShaderTransformer.splitLines("\na"));
        assertArrayEquals(new String[] {"a", "", "b"}, CompatShaderTransformer.splitLines("a\n\nb"));
        assertArrayEquals(new String[] {"a", "", "b"}, CompatShaderTransformer.splitLines("a\r\n\rb"));
    }

    @Test
    void splitIsStableAcrossCallsAndStillStripsPrecisionGuards() {
        final String source = "#ifdef GL_ES\r\nprecision mediump float;\r\n#endif\r\nvoid main() {}\r\n";
        for (int i = 0; i < 3; i++) {
            assertArrayEquals(
                new String[] {"#ifdef GL_ES", "precision mediump float;", "#endif", "void main() {}", ""},
                CompatShaderTransformer.splitLines(source));
            assertEquals("void main() {}\n", CompatShaderTransformer.stripGlesPrecisionGuards(source));
        }
        // CR-only sources rule the same way through the strip.
        assertEquals("void main() {}\n", CompatShaderTransformer.stripGlesPrecisionGuards(
            "#ifdef GL_ES\rprecision mediump float;\r#endif\rvoid main() {}\r"));
    }
}
