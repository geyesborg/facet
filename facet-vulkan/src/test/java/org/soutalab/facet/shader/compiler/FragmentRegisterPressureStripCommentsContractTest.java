package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the comment-stripping rulings after {@code stripCommentsPerLine}
 * gained a fast path: a line outside a block comment with no {@code //}
 * or {@code /*} opener now strips to itself instead of being rebuilt
 * character by character into an identical copy. The stripped lines
 * must not move: division and a stray {@code *}{@code /} stay code,
 * line and block comments (including one opened mid-line and closed
 * lines later) still hide mutations, and code after a block comment
 * closes on the same line is code again.
 */
class FragmentRegisterPressureStripCommentsContractTest {

    @Test
    void commentFreeAndCommentHiddenLinesRuleAsBefore() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float divided = u / 2.0;
                float lineHidden = u + 1.0; // lineHidden = 9.0;
                float blockHidden = u + 2.0;
                float afterBlock = u + 3.0;
                float mutated = u + 4.0;
                /* blockHidden = 9.0;
                   still hidden: blockHidden = 10.0; */
                void main() {
                    mutated = u / 4.0;
                    fragColor = vec4(divided, lineHidden, blockHidden, afterBlock + mutated);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float facet_rg_divided() { return u / 2.0; }"), out);
        assertTrue(out.contains("float facet_rg_lineHidden() { return u + 1.0; }"), out);
        assertTrue(out.contains("float facet_rg_blockHidden() { return u + 2.0; }"), out);
        assertTrue(out.contains("float facet_rg_afterBlock() { return u + 3.0; }"), out);
        assertTrue(out.contains("float mutated = u + 4.0;"), out);
        assertFalse(out.contains("facet_rg_mutated"), out);
    }

    @Test
    void midLineBlockOpenAndSameLineCloseRuleAsBefore() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float hidden = u + 1.0;
                float exposed = u + 2.0;
                void main() {
                    float x = u; /* hidden = 9.0;
                    hidden = 10.0; */ exposed = 9.0;
                    fragColor = vec4(hidden, exposed, x, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float facet_rg_hidden() { return u + 1.0; }"), out);
        assertTrue(out.contains("float exposed = u + 2.0;"), out);
        assertFalse(out.contains("facet_rg_exposed"), out);
    }

    @Test
    void annotateStillMarksOnlyRealLoops() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform sampler2D tex;
                layout(location = 0) in vec2 uv;
                layout(location = 1) flat in int mat;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    vec4 acc = vec4(0.0);
                    if (mat == 1) {
                        /* for (int k = 0; k < 8; k++) {
                            acc += textureLod(tex, uv, 0.0);
                            acc *= 1.0;
                            acc += vec4(1.0);
                            acc *= 2.0;
                        } */
                        for (int i = 0; i < 8; i++) {
                            vec2 p = uv / vec2(2.0);
                            vec4 s = textureLod(tex, p, 0.0);
                            s *= 1.5;
                            acc += s;
                        }
                    }
                    fragColor = acc;
                }
                """;
        String out = FragmentRegisterPressurePass.annotateBranchTextureLoops(glsl);
        assertTrue(out.contains("[[dont_unroll]] for (int i = 0; i < 8; i++)"), out);
        assertFalse(out.contains("[[dont_unroll]] for (int k"), out);
    }
}
