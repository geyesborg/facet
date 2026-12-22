package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL whitespace is ASCII, but the preprocessor line scanner in
 * {@link CompatShaderTransformer} classified line characters with
 * {@code Character.isWhitespace}, which also accepts Unicode spaces and the
 * FS-GS-RS-US controls. An em/FS-padded {@code #define} line was therefore
 * relocated into the emitted header as a canonical directive (the em pad
 * emitted verbatim before {@code #define}), and a backslash followed only by
 * an em space counted as a directive continuation, while a SOH-padded
 * {@code #define} already was not relocated. Line classification now accepts
 * ASCII whitespace only. Canonical, ASCII-padded, comment, blank and
 * trailing-backslash forms are unchanged.
 */
class CompatShaderTransformerDirectiveWhitespaceContractTest {

    private static String fragment(String preamble) {
        return "#version 120\n"
                + preamble
                + "uniform sampler2D tex;\n"
                + "varying vec2 vUv;\n"
                + "void main() {\n"
                + "    gl_FragColor = texture2D(tex, vUv);\n"
                + "}\n";
    }

    private static String transformed(String preamble) {
        CompatShaderTransformer.clearCache();
        try {
            return CompatShaderTransformer.transform(fragment(preamble), true);
        } finally {
            CompatShaderTransformer.clearCache();
        }
    }

    @Test
    void canonicalAndAsciiPaddedDefinesStillRelocate() {
        for (String preamble : new String[] {
                "#define FOO 1\n",
                "  #define FOO 1\n",
                "\t#define FOO 1\n"}) {
            String out = transformed(preamble);
            assertTrue(out.contains("#define FOO 1"), preamble + " -> " + out);
        }
    }

    @Test
    void unicodeAndControlPaddedDefinesDoNotRelocate() {
        for (String pad : new String[] {"\u2003", "\u3000", "\u001c", "\u0001"}) {
            String out = transformed(pad + "#define FOO 1\n");
            assertFalse(out.contains("#define FOO"), out);
            assertFalse(out.contains(pad + "#define"), out);
        }
    }

    @Test
    void commentAndBlankPreamblesStillTransform() {
        for (String preamble : new String[] {"// note\n", "\n", "  \t\n"}) {
            String out = transformed(preamble);
            assertTrue(out.contains("#version"), out);
            assertFalse(out.contains("#define"), out);
        }
    }
}
