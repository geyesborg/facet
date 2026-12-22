package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A Unicode-whitespace-only line inside an {@code #ifdef GL_ES} precision
 * block is content, not a blank line: GLSL whitespace is ASCII, so the block
 * is not precision-only and is kept verbatim, like a junk line already was,
 * instead of {@code String.isBlank} counting it blank and the whole block
 * being stripped with that line silently dropped. A Unicode-padded comment
 * line likewise keeps the block.
 */
class PrecisionBlockUnicodeBlankContractTest {

    private static String block(String middleLine) {
        return "#ifdef GL_ES\nprecision mediump float;\n" + middleLine + "\n#endif\nvoid main() {}\n";
    }

    @Test
    void unicodeWhitespaceOnlyLineKeepsTheBlock() {
        assertEquals(block("\u2003"), CompatShaderTransformer.stripGlesPrecisionGuards(block("\u2003")));
        assertEquals(block("\u3000"), CompatShaderTransformer.stripGlesPrecisionGuards(block("\u3000")));
        assertEquals(block("\u001c"), CompatShaderTransformer.stripGlesPrecisionGuards(block("\u001c")));
        assertEquals(block("\u2003// note"),
            CompatShaderTransformer.stripGlesPrecisionGuards(block("\u2003// note")));
    }

    @Test
    void blankCommentAndJunkLinesAreUnchanged() {
        assertEquals("void main() {}\n", CompatShaderTransformer.stripGlesPrecisionGuards(block("")));
        assertEquals("void main() {}\n", CompatShaderTransformer.stripGlesPrecisionGuards(block(" \t\u000b")));
        assertEquals("void main() {}\n", CompatShaderTransformer.stripGlesPrecisionGuards(block("  // note")));
        assertEquals(block("junk;"), CompatShaderTransformer.stripGlesPrecisionGuards(block("junk;")));
    }
}
