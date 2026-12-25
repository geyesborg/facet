package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the mutation/shadow rulings after the per-name patterns in
 * {@code isMutatedAnywhere} and {@code isShadowedOrFunctionName} became
 * lazy: they compile on the first line containing the name instead of
 * before the scan, so a global mentioned on no other line pays no
 * {@code Pattern.compile}. The rulings must not move: unused and
 * comment-only-mentioned globals still sink, and shadow declarations,
 * function names, and mutation forms still keep their global unsunk,
 * including when a longer name merely contains the candidate as a
 * prefix (the contains hit that triggers the compile).
 */
class FragmentRegisterPressureLazyNamePatternContractTest {

    @Test
    void unusedAndCommentOnlyGlobalsSink() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float unused = u + 1.0;
                float commentOnly = u + 2.0;
                float used = u * 3.0;
                // commentOnly = 9.0; vec3 commentOnly; commentOnly();
                void main() {
                    fragColor = vec4(used);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float facet_rg_unused() { return u + 1.0; }"), out);
        assertTrue(out.contains("float facet_rg_commentOnly() { return u + 2.0; }"), out);
        assertTrue(out.contains("float facet_rg_used() { return u * 3.0; }"), out);
        assertTrue(out.contains("fragColor = vec4(facet_rg_used());"), out);
    }

    @Test
    void shadowAndFunctionNamesStay() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float shadowed = u + 1.0;
                float fnName = u + 2.0;
                float clean = u * 3.0;
                float fnName() { return 2.0; }
                void main() {
                    vec3 shadowed;
                    fragColor = vec4(clean, fnName());
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float shadowed = u + 1.0;"), out);
        assertTrue(out.contains("float fnName = u + 2.0;"), out);
        assertTrue(out.contains("float facet_rg_clean() { return u * 3.0; }"), out);
        assertFalse(out.contains("facet_rg_shadowed"), out);
        assertFalse(out.contains("facet_rg_fnName"), out);
    }

    @Test
    void mutatedFormsStayAndPrefixNameSinks() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float ab = u + 1.0;
                float abc = u + 2.0;
                float bumped = u + 3.0;
                void main() {
                    abc = 5.0;
                    bumped++;
                    fragColor = vec4(ab, abc, bumped, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        // Mutating abc must not be read as mutating its prefix ab, even
        // though the abc lines are contains hits for ab.
        assertTrue(out.contains("float facet_rg_ab() { return u + 1.0; }"), out);
        assertTrue(out.contains("float abc = u + 2.0;"), out);
        assertTrue(out.contains("float bumped = u + 3.0;"), out);
        assertFalse(out.contains("facet_rg_abc"), out);
        assertFalse(out.contains("facet_rg_bumped"), out);
    }
}
