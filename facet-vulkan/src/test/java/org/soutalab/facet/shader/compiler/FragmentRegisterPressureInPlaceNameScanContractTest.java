package org.soutalab.facet.shader.compiler;

import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the mutation/shadow rulings after the per-name patterns in
 * {@code isMutatedAnywhere} and {@code isShadowedOrFunctionName} became
 * in-place {@code indexOf} scans: a recorded global mentioned on other
 * lines no longer pays three {@code Pattern.compile}s per name. The
 * rulings must not move, including the pattern quirks: {@code ==} is not
 * a mutation, a dot before the name refuses assignment and function use
 * but not prefix {@code ++}, a longer name containing the candidate as a
 * prefix is not the candidate, and a non-spacing mark glued to the name
 * joins it for the word boundary.
 */
class FragmentRegisterPressureInPlaceNameScanContractTest {

    private static boolean mutated(String name, String... lines) {
        return FragmentRegisterPressurePass.isMutatedAnywhere(lines, name, 0, Set.of("helper"));
    }

    private static boolean shadowed(String name, String... lines) {
        return FragmentRegisterPressurePass.isShadowedOrFunctionName(lines, name, 0);
    }

    @Test
    void mutationFormsRuleAsBefore() {
        assertTrue(mutated("g", "float g = 1.0;", "g = 2.0;"));
        assertTrue(mutated("g", "float g = 1.0;", "g.x += 1.0;"));
        assertTrue(mutated("g", "float g = 1.0;", "g[0]--;"));
        assertTrue(mutated("g", "float g = 1.0;", "++g;"));
        assertTrue(mutated("g", "float g = 1.0;", "x.++g;"));
        assertTrue(mutated("g", "float g = 1.0;", "helper(g);"));
        assertFalse(mutated("g", "float g = 1.0;", "float y = g + 1.0;"));
        assertFalse(mutated("g", "float g = 1.0;", "if (g == 2.0) { }"));
        assertFalse(mutated("g", "float g = 1.0;", "x.g = 1.0;"));
        assertFalse(mutated("g", "float g = 1.0;", "g.xq = 1.0;"));
        assertFalse(mutated("ab", "float ab = 1.0;", "abc = 5.0; abc++;"));
        assertFalse(mutated("g", "float g = 1.0;", "float y = g;"));
    }

    @Test
    void shadowAndFunctionFormsRuleAsBefore() {
        assertTrue(shadowed("g", "float g = 1.0;", "vec3 g;"));
        assertTrue(shadowed("g", "float g = 1.0;", "struct Foo g;"));
        assertTrue(shadowed("g", "float g = 1.0;", "float g() { return 2.0; }"));
        assertFalse(shadowed("g", "float g = 1.0;", "float y = g + 1.0;"));
        assertFalse(shadowed("g", "float g = 1.0;", "x.g();"));
        assertFalse(shadowed("g", "float g = 1.0;", "myfloat g;"));
        assertFalse(shadowed("ab", "float ab = 1.0;", "vec3 abc;"));
    }

    @Test
    void markGluedNamesKeepBoundaryRulings() {
        // A combining mark after the name joins it, so ++g<mark> and a
        // shadow declaration of g<mark> are not the plain name; a name
        // ending in an underscore still ends at a boundary before a mark.
        assertFalse(mutated("g", "float g = 1.0;", "++g\u0301;"));
        assertFalse(shadowed("g", "float g = 1.0;", "float g\u0301;"));
        assertTrue(mutated("g_", "float g_ = 1.0;", "++g_\u0301;"));
    }

    @Test
    void cleanGlobalStillSinks() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float clean = u * 3.0;
                float bumped = u + 1.0;
                void main() {
                    bumped++;
                    fragColor = vec4(clean, bumped);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float facet_rg_clean() { return u * 3.0; }"), out);
        assertFalse(out.contains("facet_rg_bumped"), out);
    }
}
