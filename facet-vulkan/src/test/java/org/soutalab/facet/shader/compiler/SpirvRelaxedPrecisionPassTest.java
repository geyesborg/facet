package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Execution tests for the RelaxedPrecision pass over real compiled modules. The only
 * non-executed seat is the optional spirv-val subprocess, which runs when the tool is
 * installed; the pass itself is always executed and judged on its output words.
 */
class SpirvRelaxedPrecisionPassTest {

    private static int[] toWords(byte[] bytes) {
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    private static byte[] toBytes(int[] words) {
        ByteBuffer buf = ByteBuffer.allocate(words.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int w : words) {
            buf.putInt(w);
        }
        return buf.array();
    }

    private static int countRelaxedPrecisionDecorations(int[] words) {
        int count = 0;
        int i = 5;
        while (i < words.length) {
            int wc = words[i] >>> 16;
            int op = words[i] & 0xFFFF;
            if (op == 71 && wc >= 3 && words[i + 2] == 0) {
                count++;
            }
            i += wc;
        }
        return count;
    }

    @Test
    void decoratesSafeShadingAluAndPassesSpirvVal() throws Exception {
        String fragGlsl = """
                #version 450
                layout(set = 0, binding = 0) uniform Ubo {
                    mat4 shadowProj;
                    vec4 fogColor;
                    vec4 sunDir;
                    float time;
                } ubo;
                layout(set = 1, binding = 0) uniform sampler2D albedoTex;
                layout(location = 0) in vec2 vUv;
                layout(location = 1) in vec3 vNormal;
                layout(location = 2) in vec3 vWorldPos;
                layout(location = 0) out vec4 fragColor;

                void main() {
                    // Coordinate & hash path (must stay FP32 via backward taint)
                    vec2 uv = vUv + vec2(sin(ubo.time) * 0.001, fract(vWorldPos.x) * 0.001);
                    vec4 albedo = texture(albedoTex, uv);
                    if (albedo.a < 0.1) {
                        discard;
                    }
                    vec4 shadowPos = ubo.shadowProj * vec4(vWorldPos, 1.0);
                    float shadowDist = shadowPos.z / shadowPos.w;
                    float shadowMask = shadowDist < 0.5 ? 0.4 : 1.0;

                    // Pure color/lighting shading chain (safe for RelaxedPrecision)
                    vec3 n = normalize(vNormal);
                    float ndotl = clamp(dot(n, normalize(ubo.sunDir.xyz)), 0.0, 1.0);
                    vec3 lit = albedo.rgb * (0.25 + 0.75 * ndotl * shadowMask);
                    vec3 finalRgb = mix(lit, ubo.fogColor.rgb, clamp(0.15 * ndotl, 0.0, 1.0));
                    fragColor = vec4(finalRgb, albedo.a);
                }
                """;
        int[] compiled = toWords(ModShaderCompiler.compile(fragGlsl, false));
        // Below default size threshold -> untouched
        assertSame(compiled, SpirvRelaxedPrecisionPass.rewrite(compiled));

        // With explicit threshold = 1 -> decorates shading chain
        int[] rewritten = SpirvRelaxedPrecisionPass.rewrite(compiled, 1);
        int added = countRelaxedPrecisionDecorations(rewritten) - countRelaxedPrecisionDecorations(compiled);
        assertTrue(added >= 5, "Expected >=5 RelaxedPrecision decorations on shading ALU, got " + added);
        assertEquals(compiled.length + added * 3, rewritten.length);

        // Validate rewritten SPIR-V binary with spirv-val if installed in the environment.
        Path spirvVal = Path.of("/usr/bin/spirv-val");
        if (Files.isExecutable(spirvVal)) {
            Path tmp = Files.createTempFile("facet-relaxed-prec-", ".spv");
            try {
                Files.write(tmp, toBytes(rewritten));
                Process proc = new ProcessBuilder(spirvVal.toString(), tmp.toString())
                        .redirectErrorStream(true)
                        .start();
                String output = new String(proc.getInputStream().readAllBytes());
                int exit = proc.waitFor();
                assertEquals(0, exit, "spirv-val rejected rewritten module:\n" + output);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }

    /** Opcode of every instruction that carries a RelaxedPrecision decoration; ext-inst as 1000 + number. */
    private static java.util.List<Integer> relaxedOps(int[] words) {
        java.util.Set<Integer> relaxed = new java.util.HashSet<>();
        java.util.List<Integer> ops = new java.util.ArrayList<>();
        for (int i = 5; i < words.length; i += words[i] >>> 16) {
            int op = words[i] & 0xFFFF;
            if (op == 71 && words[i + 2] == 0) {
                relaxed.add(words[i + 1]);
            } else if ((words[i] >>> 16) >= 4 && op != 71 && relaxed.contains(words[i + 2])) {
                ops.add(op == 12 ? 1000 + words[i + 4] : op);
            }
        }
        return ops;
    }

    @Test
    void distanceMathStaysFp32BecauseItsSquareOverflowsFp16() {
        int[] rewritten = SpirvRelaxedPrecisionPass.rewrite(toWords(ModShaderCompiler.compile("""
                #version 450
                layout(set = 0, binding = 0) uniform Ubo { mat4 modelView; vec3 cameraPosition; } ubo;
                layout(set = 1, binding = 0) uniform sampler2D albedoTex;
                layout(location = 0) in vec3 playerPos;
                layout(location = 1) in vec2 uv;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    vec3 viewPos = (ubo.modelView * vec4(playerPos, 1.0)).xyz;
                    float squared = dot(viewPos, viewPos);
                    float distance = length(playerPos + ubo.cameraPosition);
                    vec3 toLight = normalize(viewPos);
                    vec3 albedo = texture(albedoTex, uv).rgb;
                    float fog = clamp(squared * 0.00001 + distance * 0.001, 0.0, 1.0);
                    fragColor = vec4(albedo * albedo * (0.5 + 0.5 * toLight.y) * (1.0 - fog), 1.0);
                }
                """, false)), 1);
        java.util.List<Integer> ops = relaxedOps(rewritten);
        assertTrue(!ops.contains(148), "dot(viewPos, viewPos) must stay FP32, relaxed ops " + ops);
        assertTrue(!ops.contains(1066), "length() of a position must stay FP32, relaxed ops " + ops);
        assertTrue(!ops.contains(1069), "normalize() of a position must stay FP32, relaxed ops " + ops);
        assertTrue(!ops.contains(1043), "clamp() of a distance must stay FP32, relaxed ops " + ops);
        assertTrue(ops.contains(133), "Texture colour math must still relax, relaxed ops " + ops);
    }

    @Test
    void rayMarchPositionStaysFp32AcrossTheLoop() {
        int[] compiled = toWords(ModShaderCompiler.compile("""
                #version 450
                layout(set = 1, binding = 0) uniform sampler2D noiseTex;
                layout(set = 1, binding = 1) uniform sampler2D stepTex;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    vec2 stride = texture(stepTex, uv).xy;
                    vec2 position = stride;
                    float density = 0.0;
                    for (int i = 0; i < 64; i++) {
                        density += texture(noiseTex, position).r;
                        position += stride;
                    }
                    fragColor = vec4(density);
                }
                """, false));
        int[] rewritten = SpirvRelaxedPrecisionPass.rewrite(compiled, 1);
        java.util.Set<Integer> relaxed = new java.util.HashSet<>();
        java.util.Set<Integer> phiInputs = new java.util.HashSet<>();
        java.util.Set<Integer> coordinates = new java.util.HashSet<>();
        java.util.Map<Integer, int[]> phis = new java.util.HashMap<>();
        for (int i = 5; i < rewritten.length; i += rewritten[i] >>> 16) {
            int op = rewritten[i] & 0xFFFF;
            if (op == 71 && rewritten[i + 2] == 0) {
                relaxed.add(rewritten[i + 1]);
            } else if (op == 245) {
                phis.put(rewritten[i + 2], new int[]{rewritten[i + 3], rewritten[i + 5]});
            } else if (op == 87 || op == 88) {
                coordinates.add(rewritten[i + 4]);
            }
        }
        for (java.util.Map.Entry<Integer, int[]> phi : phis.entrySet()) {
            if (coordinates.contains(phi.getKey())) {
                phiInputs.add(phi.getValue()[0]);
                phiInputs.add(phi.getValue()[1]);
            }
        }
        assertTrue(!phiInputs.isEmpty(), "The loop must carry the sampled position through a phi.");
        phiInputs.retainAll(relaxed);
        assertTrue(phiInputs.isEmpty(), "Loop-carried position is relaxed: " + phiInputs);
    }

    @Test
    void leavesVertexShadersUntouched() {
        String vertGlsl = """
                #version 450
                layout(location = 0) in vec3 inPos;
                layout(location = 0) out vec3 outColor;
                void main() {
                    outColor = clamp(inPos * 0.5 + 0.5, 0.0, 1.0);
                    gl_Position = vec4(inPos, 1.0);
                }
                """;
        int[] compiled = toWords(ModShaderCompiler.compile(vertGlsl, true));
        assertSame(compiled, SpirvRelaxedPrecisionPass.rewrite(compiled, 1));
    }

    @Test
    void malformedModulesPassThroughUntouched() {
        org.junit.jupiter.api.Assertions.assertNull(SpirvRelaxedPrecisionPass.rewrite(null, 1));
        int[] tooShort = {0x07230203, 0x00010500, 0, 10};
        assertSame(tooShort, SpirvRelaxedPrecisionPass.rewrite(tooShort, 1));
        int[] badMagic = {0xDEADBEEF, 0x00010500, 0, 10, 0, 0};
        assertSame(badMagic, SpirvRelaxedPrecisionPass.rewrite(badMagic, 1));
        int[] badBound = {0x07230203, 0x00010500, 0, 1, 0, 0};
        assertSame(badBound, SpirvRelaxedPrecisionPass.rewrite(badBound, 1));
        int[] hugeBound = {0x07230203, 0x00010500, 0, 2_000_000, 0, 0};
        assertSame(hugeBound, SpirvRelaxedPrecisionPass.rewrite(hugeBound, 1));
    }

    @Test
    void theSizeGateIsExactAndThePassIsIdempotent() {
        String fragGlsl = """
                #version 450
                layout(location = 0) in vec3 vNormal;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    vec3 n = normalize(vNormal);
                    float ndotl = clamp(dot(n, vec3(0.0, 1.0, 0.0)), 0.0, 1.0);
                    fragColor = vec4(vec3(0.25 + 0.75 * ndotl), 1.0);
                }
                """;
        int[] compiled = toWords(ModShaderCompiler.compile(fragGlsl, false));
        assertSame(compiled, SpirvRelaxedPrecisionPass.rewrite(compiled, compiled.length + 1),
                "one word below the gate: untouched");
        int[] rewritten = SpirvRelaxedPrecisionPass.rewrite(compiled, compiled.length);
        int decorations = countRelaxedPrecisionDecorations(rewritten);
        assertTrue(decorations > countRelaxedPrecisionDecorations(compiled),
                "exactly at the gate: the pass runs");
        int[] twice = SpirvRelaxedPrecisionPass.rewrite(rewritten, 1);
        assertEquals(decorations, countRelaxedPrecisionDecorations(twice),
                "a second pass adds no duplicate decorations");
    }
}
