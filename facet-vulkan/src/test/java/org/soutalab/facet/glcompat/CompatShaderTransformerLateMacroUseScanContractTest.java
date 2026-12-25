package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A late {@code #define}/{@code #undef} (after GLSL tokens) may relocate
 * into the emitted header only when the macro name has no whole-word use
 * in the preceding shader. That check used to compile a fresh
 * {@code \b<name>\b} pattern and regex-scan the whole preceding shader
 * per late macro; it now scans occurrences with {@code indexOf} and
 * rules the same word boundaries ({@code [A-Za-z0-9_]} on both sides).
 * Relocation is observable as the directive landing in the header,
 * before the body; a name already used keeps the directive in place
 * (the transform falls back, leaving it after the body declarations).
 * Substring-only mentions ({@code FOOBAR}, {@code xFOO}, {@code FOO1})
 * are not uses, a member-style {@code .FOO} is, exactly as the regex
 * ruled.
 */
class CompatShaderTransformerLateMacroUseScanContractTest {

    private static String fragment(String bodyDecl, String directive) {
        return "#version 120\n"
                + "uniform sampler2D tex;\n"
                + "varying vec2 vUv;\n"
                + bodyDecl + "\n"
                + directive + "\n"
                + "void main() {\n"
                + "    gl_FragColor = texture2D(tex, vUv);\n"
                + "}\n";
    }

    private static String transformed(String bodyDecl, String directive) {
        CompatShaderTransformer.clearCache();
        try {
            return CompatShaderTransformer.transform(fragment(bodyDecl, directive), true);
        } finally {
            CompatShaderTransformer.clearCache();
        }
    }

    private static void assertRelocated(String bodyDecl, String directive) {
        String out = transformed(bodyDecl, directive);
        int at = out.indexOf(directive);
        assertTrue(at >= 0 && at < out.indexOf("sampler2D"),
                "expected relocation into header: " + bodyDecl + " / " + directive + " -> " + out);
    }

    private static void assertNotRelocated(String bodyDecl, String directive) {
        String out = transformed(bodyDecl, directive);
        int at = out.indexOf(directive);
        assertTrue(at > out.indexOf("sampler2D"),
                "expected directive left in place: " + bodyDecl + " / " + directive + " -> " + out);
    }

    @Test
    void unusedLateDefineRelocates() {
        assertRelocated("float other = 1.0;", "#define FOO 1");
    }

    @Test
    void substringOnlyMentionsAreNotUses() {
        assertRelocated("float FOOBAR = 1.0;", "#define FOO 1");
        assertRelocated("float xFOO = 1.0;", "#define FOO 1");
        assertRelocated("float FOO1 = 1.0;", "#define FOO 1");
        assertRelocated("float _FOO = 1.0;", "#define FOO 1");
    }

    @Test
    void wholeWordUseBlocksRelocation() {
        assertNotRelocated("float FOO = 1.0;", "#define FOO 1");
        assertNotRelocated("float other = vUv.FOO;", "#define FOO 1");
        assertNotRelocated("float FOOBAR = FOO;", "#define FOO 1");
    }

    @Test
    void lateUndefFollowsTheSameRule() {
        assertRelocated("float FOOBAR = 1.0;", "#undef FOO");
        assertNotRelocated("float FOO = 1.0;", "#undef FOO");
    }
}
