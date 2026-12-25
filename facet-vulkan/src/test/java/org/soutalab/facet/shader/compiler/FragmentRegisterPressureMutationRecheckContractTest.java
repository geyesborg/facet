package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the candidate filter's mutation ruling after the redundant second
 * {@code isMutatedAnywhere} scan was dropped for candidates whose
 * declaration line is the one the mutated-globals sweep recorded: a clean
 * global still sinks, every mutation form still keeps its global (and its
 * dependents) unsunk, and a duplicate declaration still does not sink.
 */
class FragmentRegisterPressureMutationRecheckContractTest {

    @Test
    void cleanGlobalSinksAndMutatedFormsStay() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float assigned = u;
                vec3 swizzled = vec3(u);
                float incremented = u + 1.0;
                float depOnMutated = assigned + 1.0;
                float clean = u * 3.0;
                void main() {
                    assigned = 2.0;
                    swizzled.x = 1.0;
                    incremented++;
                    fragColor = vec4(assigned, depOnMutated, clean, incremented) + vec4(swizzled, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float assigned = u;"), out);
        assertTrue(out.contains("vec3 swizzled = vec3(u);"), out);
        assertTrue(out.contains("float incremented = u + 1.0;"), out);
        assertTrue(out.contains("float depOnMutated = assigned + 1.0;"), out);
        assertTrue(out.contains("float facet_rg_clean() { return u * 3.0; }"), out);
        assertFalse(out.contains("facet_rg_assigned"), out);
        assertFalse(out.contains("facet_rg_swizzled"), out);
        assertFalse(out.contains("facet_rg_incremented"), out);
    }

    @Test
    void inoutArgumentAndPrefixNamesKeepTheirRulings() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float passedOut = u + 2.0;
                float ab = u + 1.0;
                float abc = u + 4.0;
                void mutate(inout float x) { x *= 2.0; }
                void main() {
                    mutate(passedOut);
                    abc = 5.0;
                    fragColor = vec4(passedOut, ab, abc, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float passedOut = u + 2.0;"), out);
        assertTrue(out.contains("float abc = u + 4.0;"), out);
        // Mutating abc must not be read as mutating its prefix ab.
        assertTrue(out.contains("float facet_rg_ab() { return u + 1.0; }"), out);
        assertFalse(out.contains("facet_rg_passedOut"), out);
        assertFalse(out.contains("facet_rg_abc"), out);
    }

    @Test
    void duplicateDeclarationDoesNotSink() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float dup = u;
                float dup = u * 2.0;
                float clean = u * 3.0;
                void main() {
                    fragColor = vec4(dup, clean, 1.0, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertFalse(out.contains("facet_rg_dup"), out);
        assertTrue(out.contains("float facet_rg_clean() { return u * 3.0; }"), out);
    }
}
