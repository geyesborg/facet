package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The register-pressure pass cuts the whole fragment shader into lines
 * with a single indexOf pass presized from an estimated line length
 * (batch benchmarking showed a count-then-cut scan slower than the old
 * split's JDK fast path), and {@code apply} hands its rewritten lines
 * straight to {@code annotateBranchTextureLoops} instead of joining
 * them for a re-split. The cut
 * is exactly the old {@code split("\n", -1)} ruling: trailing empty
 * lines survive, a {@code \r} stays at the end of its line, and a final
 * line with no newline is kept as is.
 */
class FragmentRegisterPressureLineSplitContractTest {

    private static final String LOOP_SHADER = """
            #version 450
            layout(set = 0, binding = 0) uniform sampler2D tex;
            layout(location = 0) in vec2 uv;
            layout(location = 1) flat in int mat;
            layout(location = 0) out vec4 fragColor;
            float a = 1.5;
            void main() {
                vec4 acc = vec4(0.0);
                if (mat == 1) {
                    for (int i = 0; i < 8; i++) {
                        vec2 p = uv + vec2(float(i) * 0.01);
                        vec4 s = textureLod(tex, p, 0.0);
                        s *= a;
                        acc += s;
                    }
                }
                fragColor = acc;
            }
            """;

    @Test
    void trailingBlankLinesSurviveAnnotation() {
        String out = FragmentRegisterPressurePass.apply(LOOP_SHADER + "\n\n", 1);
        assertTrue(out.contains("[[dont_unroll]] for (int i = 0; i < 8; i++)"), out);
        assertTrue(out.endsWith("}\n\n\n"), out);
    }

    @Test
    void carriageReturnsStayAtLineEnds() {
        String crlf = LOOP_SHADER.replace("\n", "\r\n");
        String out = FragmentRegisterPressurePass.apply(crlf, 1);
        assertTrue(out.contains("[[dont_unroll]] for (int i = 0; i < 8; i++) {\r\n"), out);
        assertTrue(out.endsWith("}\r\n"), out);
    }

    @Test
    void finalLineWithoutNewlineIsKept() {
        String glsl = "#version 450\n"
                + "layout(set = 0, binding = 0) uniform Ubo { float u; };\n"
                + "layout(location = 0) out vec4 fragColor;\n"
                + "float a = u * 2.0;\n"
                + "void main() {\n"
                + "    fragColor = vec4(a);\n"
                + "}";
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float facet_rg_a() { return u * 2.0; }"), out);
        assertTrue(out.endsWith("}"), out);
        assertEquals(-1, out.indexOf("}\n", out.length() - 2), out);
    }

    @Test
    void blankLinesBetweenDeclarationsArePreserved() {
        String glsl = "#version 450\n"
                + "layout(set = 0, binding = 0) uniform Ubo { float u; };\n"
                + "\n\n"
                + "layout(location = 0) out vec4 fragColor;\n"
                + "float a = u * 2.0;\n"
                + "\n"
                + "void main() {\n"
                + "    fragColor = vec4(a);\n"
                + "}\n";
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("};\n\n\nlayout(location = 0)"), out);
        assertTrue(out.contains("float facet_rg_a() { return u * 2.0; }\n\nvoid main()"), out);
    }

    @Test
    void emptyAndNewlineOnlySourcesPassThrough() {
        assertSame("", FragmentRegisterPressurePass.apply(""));
        String newline = "\n";
        assertSame(newline, FragmentRegisterPressurePass.apply(newline));
        assertSame(newline, FragmentRegisterPressurePass.annotateBranchTextureLoops(newline));
    }
}
