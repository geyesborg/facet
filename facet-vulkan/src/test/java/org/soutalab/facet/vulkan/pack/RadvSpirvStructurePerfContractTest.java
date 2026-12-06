package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRDriverProperties;
import org.lwjgl.vulkan.VK13;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK13.*;

/**
 * Contract tests for PR-C SPIR-V / RADV structural optimizations:
 * <ol>
 *   <li>AMD RADV Wave32 {@code subgroupSizeControl} gating (strictly off on Intel and non-fullscreen passes).</li>
 *   <li>{@code ModGlslTranslator} {@code fastSqrt = true} eliminates {@code GLSL.std.450 Pow} in SPIR-V.</li>
 *   <li>Read-only depth attachment ({@code VK_IMAGE_LAYOUT_DEPTH_READ_ONLY_OPTIMAL}) + Depth Bounds Test
 *       eligibility gating, SPIR-V sky-discard proof, and pipeline request validation.</li>
 * </ol>
 */
class RadvSpirvStructurePerfContractTest {

    private static int[] compileFragmentWords(String glsl) {
        byte[] bytes = ModShaderCompiler.compile(glsl, false);
        assertNotNull(bytes);
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    @Test
    void radvWave32GateFiresOnlyOnRadvHeavyFullscreenFragmentWithFeatureAndStageSupport() {
        int[] heavyFrag = new int[PackPipelineFactory.RADV_WAVE32_MIN_FRAGMENT_WORDS];
        int[] lightFrag = new int[PackPipelineFactory.RADV_WAVE32_MIN_FRAGMENT_WORDS - 1];
        int radv = KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR;
        int intelMesa = KHRDriverProperties.VK_DRIVER_ID_INTEL_OPEN_SOURCE_MESA_KHR;
        int intelWin = KHRDriverProperties.VK_DRIVER_ID_INTEL_PROPRIETARY_WINDOWS_KHR;
        int nvidia = KHRDriverProperties.VK_DRIVER_ID_NVIDIA_PROPRIETARY_KHR;

        // Happy path: RADV RDNA2 (min=32, max=64) + fragment stage + heavy fullscreen + probe ON.
        assertTrue(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, true, VK_SHADER_STAGE_FRAGMENT_BIT | VK_SHADER_STAGE_COMPUTE_BIT,
                32, 64, true, heavyFrag, true));

        // Intel GPUs must NEVER trigger subgroupSizeControl Wave32 (VUID-02756 guard).
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                intelMesa, true, VK_SHADER_STAGE_FRAGMENT_BIT, 8, 32, true, heavyFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                intelWin, true, VK_SHADER_STAGE_FRAGMENT_BIT, 8, 32, true, heavyFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                nvidia, true, VK_SHADER_STAGE_FRAGMENT_BIT, 32, 32, true, heavyFrag, true));

        // Missing feature, missing fragment stage bit, unsupported size range, small shader, non-fullscreen, or probe OFF.
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, false, VK_SHADER_STAGE_FRAGMENT_BIT, 32, 64, true, heavyFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, true, VK_SHADER_STAGE_COMPUTE_BIT, 32, 64, true, heavyFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, true, VK_SHADER_STAGE_FRAGMENT_BIT, 64, 64, true, heavyFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, true, VK_SHADER_STAGE_FRAGMENT_BIT, 32, 64, true, lightFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, true, VK_SHADER_STAGE_FRAGMENT_BIT, 32, 64, false, heavyFrag, true));
        assertFalse(PackPipelineFactory.shouldRequestRadvFragmentWave32(
                radv, true, VK_SHADER_STAGE_FRAGMENT_BIT, 32, 64, true, heavyFrag, false));
    }

    @Test
    void fastSqrtEliminatesSpirvPowExtInstForHalfAndQuarterExponents() {
        String vert = "#version 120\nvoid main() { gl_Position = vec4(0.0, 0.0, 0.0, 1.0); }\n";
        String frag = """
                #version 120
                uniform vec3 tint;
                uniform float factor;
                void main() {
                    float a = pow(factor, 0.5);
                    vec3 b = pow(tint, vec3(0.25));
                    gl_FragColor = vec4(b * a, 1.0);
                }
                """;
        ModGlslTranslator.Result res = ModGlslTranslator.translatePack(vert, frag);
        assertTrue(res.ok(), () -> "translation failed: " + res.failure());
        assertTrue(res.fragment().contains("facet_pow_guard_half("));
        assertTrue(res.fragment().contains("facet_pow_guard_quarter("));

        int[] words = compileFragmentWords(res.fragment());
        int powCount = 0;
        int sqrtCount = 0;
        int i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (wc <= 0) {
                break;
            }
            // OpExtInst (12): words[i+4] is GLSL.std.450 instruction number (Pow=26, Sqrt=31).
            if (op == 12 && wc >= 5) {
                if (words[i + 4] == 26) {
                    powCount++;
                } else if (words[i + 4] == 31) {
                    sqrtCount++;
                }
            }
            i += wc;
        }
        assertEquals(0, powCount, "fastSqrt=true must emit zero GLSL.std.450 Pow ops for 0.5/0.25");
        assertTrue(sqrtCount >= 3, "expected at least 3 Sqrt ops (1 for 0.5 + 2 for 0.25), got " + sqrtCount);
    }

    @Test
    void spirvSkyDiscardProofDistinguishesSkyDiscardFromSkyRenderingShaders() {
        String skyDiscardGlsl = """
                #version 450
                layout(set = 0, binding = 1) uniform sampler2D depthtex0;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 outColor;
                void main() {
                    float d = textureLod(depthtex0, uv, 0.0).r;
                    if (d >= 1.0) discard;
                    outColor = vec4(d, d, d, 1.0);
                }
                """;
        String skyRenderGlsl = """
                #version 450
                layout(set = 0, binding = 1) uniform sampler2D depthtex0;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 outColor;
                void main() {
                    float d = textureLod(depthtex0, uv, 0.0).r;
                    vec3 col = d >= 1.0 ? vec3(0.2, 0.5, 0.9) : vec3(d);
                    outColor = vec4(col, 1.0);
                }
                """;
        assertTrue(PackFrameExecutor.spirvProvesSkyDiscard(compileFragmentWords(skyDiscardGlsl), Set.of(1)));
        assertFalse(PackFrameExecutor.spirvProvesSkyDiscard(compileFragmentWords(skyRenderGlsl), Set.of(1)));
        assertFalse(PackFrameExecutor.spirvProvesSkyDiscard(compileFragmentWords(skyDiscardGlsl), Set.of(2)));
    }

    @Test
    void readOnlyDepthEarlyZEligibilityAndPipelineValidationEnforceSafety() {
        ActiveRenderTargets loadColor = new ActiveRenderTargets(
                List.of(new ActiveRenderTargets.RenderTargetView(
                        101L, VK_FORMAT_R16G16B16A16_SFLOAT,
                        ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE)),
                null, 1280, 720);
        ActiveRenderTargets clearColor = new ActiveRenderTargets(
                List.of(new ActiveRenderTargets.RenderTargetView(
                        101L, VK_FORMAT_R16G16B16A16_SFLOAT,
                        ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE)),
                null, 1280, 720);
        BlendStateSpec opaque = BlendStateSpec.opaque(1);
        BlendStateSpec blended = new BlendStateSpec(List.of(AttachmentBlendSpec.alphaBlend()));

        // Eligible when probe ON, depthBounds enabled, non-swapchain, matching extent, no clear, no blend, sky discard proven.
        assertTrue(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, true, false, true, false, false, 1280, 720,
                loadColor, opaque, true, false, true));

        // Rejected on CLEAR, blend ON, swapchain, missing depthBounds feature, extent mismatch, storage depth, or probe OFF.
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, true, false, true, false, false, 1280, 720,
                clearColor, opaque, true, false, true));
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, true, false, true, false, false, 1280, 720,
                loadColor, blended, true, false, true));
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, false, false, true, false, false, 1280, 720,
                loadColor, opaque, true, false, true));
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, true, true, true, false, false, 1280, 720,
                loadColor, opaque, true, false, true));
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, true, false, true, false, false, 640, 360,
                loadColor, opaque, true, false, true));
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                true, true, false, true, false, false, 1280, 720,
                loadColor, opaque, true, true, true));
        assertFalse(PackFrameExecutor.isFullscreenReadOnlyDepthEarlyZEligible(
                false, true, false, true, false, false, 1280, 720,
                loadColor, opaque, true, false, true));

        // PackAttachments stage mask for DEPTH_READ_ONLY_OPTIMAL must cover early/late tests and fragment sampling.
        long roStages = PackAttachments.stageMaskForLayout(VK_IMAGE_LAYOUT_DEPTH_READ_ONLY_OPTIMAL);
        assertTrue((roStages & VK13.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT) != 0);
        assertTrue((roStages & VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT) != 0);

        // PackPipelineFactory validation rejects depthBoundsTest without depth attachment or with depthWrite=true.
        int[] dummy = new int[]{0x07230203, 0x00010500, 0, 1, 0};
        PackPipelineFactory.GraphicsRequest noDepthFormat = new PackPipelineFactory.GraphicsRequest(
                "bad-no-depth", dummy, dummy, null, 1L,
                List.of(VK_FORMAT_R16G16B16A16_SFLOAT), VK_FORMAT_UNDEFINED,
                opaque, false, false, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                DepthCompareOp.DEFAULT, true, true, 0.0f, 0.999999f);
        assertThrows(IllegalArgumentException.class,
                () -> PackPipelineFactory.validateGraphicsRequest(noDepthFormat));

        PackPipelineFactory.GraphicsRequest withDepthWrite = new PackPipelineFactory.GraphicsRequest(
                "bad-depth-write", dummy, dummy, null, 1L,
                List.of(VK_FORMAT_R16G16B16A16_SFLOAT), VK_FORMAT_D32_SFLOAT,
                opaque, false, true, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                DepthCompareOp.DEFAULT, true, true, 0.0f, 0.999999f);
        assertThrows(IllegalArgumentException.class,
                () -> PackPipelineFactory.validateGraphicsRequest(withDepthWrite));
    }
}
