package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit and {@code spirv-val} validation tests for {@link SpirvExplicitLodZeroPass}.
 */
class SpirvExplicitLodZeroPassTest {

    private static final int OP_IMAGE_SAMPLE_IMPLICIT_LOD = 87;
    private static final int OP_IMAGE_SAMPLE_EXPLICIT_LOD = 88;
    private static final int OP_IMAGE_SAMPLE_DREF_IMPLICIT_LOD = 89;
    private static final int OP_IMAGE_SAMPLE_DREF_EXPLICIT_LOD = 90;

    private static int[] compileFragment(String glsl) {
        byte[] bytes = ModShaderCompiler.compile(glsl, false);
        assertNotNull(bytes, "shaderc compile must succeed");
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    private static int countOpcode(int[] words, int targetOp) {
        int count = 0;
        int i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (wc <= 0) {
                break;
            }
            if (op == targetOp) {
                count++;
            }
            i += wc;
        }
        return count;
    }

    private static void validateWithSpirvValIfPresent(int[] words) throws IOException, InterruptedException {
        Path spirvVal = Path.of("/usr/bin/spirv-val");
        if (!Files.isExecutable(spirvVal)) {
            return;
        }
        Path tmp = Files.createTempFile("facet-explicit-lod-test-", ".spv");
        try {
            ByteBuffer buf = ByteBuffer.allocate(words.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            buf.asIntBuffer().put(words);
            Files.write(tmp, buf.array());
            Process proc = new ProcessBuilder(spirvVal.toString(), tmp.toString())
                    .redirectErrorStream(true)
                    .start();
            String output = new String(proc.getInputStream().readAllBytes());
            int exit = proc.waitFor();
            assertEquals(0, exit, () -> "spirv-val rejected rewritten SPIR-V:\n" + output);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Test
    void rewritesSingleMipImplicitLodOnlyAndPreservesMultiMipAndBias() throws Exception {
        String glsl = """
                #version 450
                layout(set = 0, binding = 1) uniform sampler2D colortex0;
                layout(set = 0, binding = 2) uniform sampler2D colortex1;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 outColor;
                void main() {
                    vec4 a = texture(colortex0, uv);
                    vec4 b = texture(colortex1, uv);
                    vec4 c = texture(colortex0, uv, 1.5);
                    outColor = a + b + c;
                }
                """;
        int[] orig = compileFragment(glsl);
        assertEquals(3, countOpcode(orig, OP_IMAGE_SAMPLE_IMPLICIT_LOD));
        assertEquals(0, countOpcode(orig, OP_IMAGE_SAMPLE_EXPLICIT_LOD));

        // Only binding 1 (colortex0) has mipLevels == 1; binding 2 (colortex1) is mipmapped.
        int[] rewritten = SpirvExplicitLodZeroPass.rewrite(orig, Set.of(1));
        assertNotSame(orig, rewritten);
        // binding 1 plain sample rewritten -> ExplicitLod; binding 2 and binding 1 with Bias stay ImplicitLod.
        assertEquals(2, countOpcode(rewritten, OP_IMAGE_SAMPLE_IMPLICIT_LOD));
        assertEquals(1, countOpcode(rewritten, OP_IMAGE_SAMPLE_EXPLICIT_LOD));
        validateWithSpirvValIfPresent(rewritten);

        // Idempotency: running a second time must return the exact same array reference.
        int[] second = SpirvExplicitLodZeroPass.rewrite(rewritten, Set.of(1));
        assertSame(rewritten, second);
    }

    @Test
    void rewritesTextureOffsetWithConstOffsetAndAllocatesFloatZeroIfMissing() throws Exception {
        // Deliberately avoid writing literal 0.0 in the shader so float32 0.0 may need allocation.
        String glsl = """
                #version 450
                layout(set = 0, binding = 3) uniform sampler2D colortex2;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 outColor;
                void main() {
                    vec4 a = textureOffset(colortex2, uv, ivec2(1, -1));
                    outColor = a;
                }
                """;
        int[] orig = compileFragment(glsl);
        assertEquals(1, countOpcode(orig, OP_IMAGE_SAMPLE_IMPLICIT_LOD));

        int[] rewritten = SpirvExplicitLodZeroPass.rewrite(orig, Set.of(3));
        assertNotSame(orig, rewritten);
        assertEquals(0, countOpcode(rewritten, OP_IMAGE_SAMPLE_IMPLICIT_LOD));
        assertEquals(1, countOpcode(rewritten, OP_IMAGE_SAMPLE_EXPLICIT_LOD));
        assertTrue(rewritten[3] >= orig[3], "SPIR-V header bound must not shrink");
        validateWithSpirvValIfPresent(rewritten);
    }

    @Test
    void rewritesShadowDrefImplicitLodOnSingleMipShadowTarget() throws Exception {
        String glsl = """
                #version 450
                layout(set = 0, binding = 4) uniform sampler2DShadow shadowtex0;
                layout(location = 0) in vec3 shadowCoord;
                layout(location = 0) out vec4 outColor;
                void main() {
                    float s = texture(shadowtex0, shadowCoord);
                    outColor = vec4(s);
                }
                """;
        int[] orig = compileFragment(glsl);
        assertEquals(1, countOpcode(orig, OP_IMAGE_SAMPLE_DREF_IMPLICIT_LOD));

        int[] rewritten = SpirvExplicitLodZeroPass.rewrite(orig, Set.of(4));
        assertNotSame(orig, rewritten);
        assertEquals(0, countOpcode(rewritten, OP_IMAGE_SAMPLE_DREF_IMPLICIT_LOD));
        assertEquals(1, countOpcode(rewritten, OP_IMAGE_SAMPLE_DREF_EXPLICIT_LOD));
        validateWithSpirvValIfPresent(rewritten);
    }
}
