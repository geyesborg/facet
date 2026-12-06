package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import static org.junit.jupiter.api.Assertions.*;

class FragmentRegisterPressurePassTest {

    @Test
    void sinksReadOnlyGlobalsAndRewritesReferences() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float sunAngle; float rainFactor; };
                layout(location = 0) out vec4 fragColor;
                float a = sunAngle * 2.0;
                vec3 b = vec3(a, 1.0 - rainFactor, a + rainFactor);
                void main() {
                    fragColor = vec4(b, a);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float facet_rg_a() { return sunAngle * 2.0; }"), out);
        assertTrue(out.contains("vec3 facet_rg_b() { return vec3(facet_rg_a(), 1.0 - rainFactor, facet_rg_a() + rainFactor); }"), out);
        assertTrue(out.contains("fragColor = vec4(facet_rg_b(), facet_rg_a());"), out);
        byte[] spv = ModShaderCompiler.compile(out, false);
        assertNotNull(spv);
        assertTrue(spv.length >= 20);
    }

    @Test
    void skipsMutatedGlobalsAndDependentsOnMutatedGlobals() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float mutG = u;
                float depOnMut = mutG + 1.0;
                float pureG = u * 3.0;
                void main() {
                    mutG = 2.0;
                    fragColor = vec4(mutG, depOnMut, pureG, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float mutG = u;"), "mutated global must stay a variable");
        assertTrue(out.contains("float depOnMut = mutG + 1.0;"), "dependent on mutated global must not be sunk");
        assertTrue(out.contains("float facet_rg_pureG() { return u * 3.0; }"), "independent pure global should sink");
        assertNotNull(ModShaderCompiler.compile(out, false));
    }

    @Test
    void skipsImpureDerivativeAndTextureInitializers() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform sampler2D tex;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 fragColor;
                vec2 duv = dFdx(uv);
                vec4 sampled = texture(tex, uv);
                vec2 scaled = duv * 2.0;
                void main() {
                    fragColor = sampled + vec4(scaled, 0.0, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("vec2 duv = dFdx(uv);"), "dFdx initializer must not sink into branches");
        assertTrue(out.contains("vec4 sampled = texture(tex, uv);"), "texture initializer must not sink");
        assertTrue(out.contains("vec2 facet_rg_scaled() { return duv * 2.0; }"), "pure derivative-derived value can sink");
        assertNotNull(ModShaderCompiler.compile(out, false));
    }

    @Test
    void skipsShadowedIdentifiersAndOutInoutArguments() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float shadowed = u + 1.0;
                float passedOut = u + 2.0;
                float clean = u + 3.0;
                void mutate(inout float x) { x *= 2.0; }
                float helper(float shadowed) { return shadowed * 0.5; }
                void main() {
                    mutate(passedOut);
                    fragColor = vec4(helper(clean), passedOut, shadowed, 1.0);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("float shadowed = u + 1.0;"), "shadowed by parameter must be skipped");
        assertTrue(out.contains("float passedOut = u + 2.0;"), "passed to inout function must be skipped");
        assertTrue(out.contains("float facet_rg_clean() { return u + 3.0; }"), "clean global should sink");
        assertNotNull(ModShaderCompiler.compile(out, false));
    }

    @Test
    void leavesLowPressureShaderUntouchedWithDefaultThreshold() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { float u; };
                layout(location = 0) out vec4 fragColor;
                float a = u * 2.0;
                void main() {
                    fragColor = vec4(a);
                }
                """;
        String out = FragmentRegisterPressurePass.apply(glsl);
        assertSame(glsl, out, "below-threshold shader must be returned untouched");
    }

    @Test
    void annotatesBranchNestedTextureLoopsWithDontUnroll() {
        String glsl = """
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
        String out = FragmentRegisterPressurePass.apply(glsl, 1);
        assertTrue(out.contains("#extension GL_EXT_control_flow_attributes : enable"), out);
        assertTrue(out.contains("[[dont_unroll]] for (int i = 0; i < 8; i++)"), out);
        assertNotNull(ModShaderCompiler.compile(out, false));
    }
}
