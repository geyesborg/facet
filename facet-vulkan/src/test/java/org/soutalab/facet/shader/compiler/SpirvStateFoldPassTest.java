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
 * Unit and {@code spirv-val} validation tests for {@link SpirvStateFoldPass}.
 */
class SpirvStateFoldPassTest {

    private static final int OP_LOAD = 61;
    private static final int OP_COPY_OBJECT = 83;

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
        Path tmp = Files.createTempFile("facet-state-fold-test-", ".spv");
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

    // The fold only rewrites a load when a zero constant of its result type
    // already exists in the module, so the fixture pins both: max(x, 0.0)
    // emits a float zero constant and max(x, 0) an int zero constant,
    // deterministically in either emission form (CI run 47711458305 folded
    // fewer than 3 loads without them).
    private static final String STATE_GLSL = """
            #version 450
            layout(set = 0, binding = 5, std140) uniform FacetModUniforms {
                float frameTime;
                float rainStrength;
                float wetness;
                int isEyeInWater;
                float nightVision;
            };
            layout(location = 0) out vec4 outColor;
            void main() {
                float rain = rainStrength * 2.0 + wetness;
                float water = max(isEyeInWater, 0) == 1 ? 0.25 : 1.0;
                float night = max(nightVision, 0.0) * 0.5;
                outColor = vec4(rain + water + night + frameTime);
            }
            """;

    // Form-agnostic census (re-enabled by the whole-block fold extension,
    // q-facet-v040-0488): local shaderc may emit per-member access-chain
    // loads while CI shaderc emits one whole-block load + OpCompositeExtract
    // per member read. Both forms must fold exactly the listed members.
    @Test
    void foldsOnlyListedStateMembersAndKeepsLiveMembers() throws Exception {
        int[] orig = compileFragment(STATE_GLSL);
        int copyBefore = countOpcode(orig, OP_COPY_OBJECT);

        // Members 1 (rainStrength), 2 (wetness), 3 (isEyeInWater) fold;
        // member 0 (frameTime) and 4 (nightVision) are not in the set.
        SpirvStateFoldPass.Result result = SpirvStateFoldPass.fold(orig, 5, Set.of(1, 2, 3));
        assertEquals(3, result.stateLoads());
        assertEquals(3, result.foldedLoads());
        assertNotSame(orig, result.words());
        assertEquals(copyBefore + 3, countOpcode(result.words(), OP_COPY_OBJECT));
        validateWithSpirvValIfPresent(result.words());

        // Idempotency: a second fold finds the accesses already replaced.
        SpirvStateFoldPass.Result second = SpirvStateFoldPass.fold(result.words(), 5, Set.of(1, 2, 3));
        assertEquals(0, second.foldedLoads());
        assertSame(result.words(), second.words());
    }

    /**
     * Synthetic whole-block module, independent of any shaderc emission
     * form: one OpLoad of the block variable plus one OpCompositeExtract
     * per member read. Only the extract naming a folded member rewrites,
     * and the output shrinks by one word per folded extract (5-word
     * extract -&gt; 4-word OpCopyObject).
     */
    @Test
    void foldsWholeBlockLoadExtracts() {
        int[] words = {
                0x07230203, 0x00010300, 0, 10, 0,
                (4 << 16) | 71, 3, 33, 5,      // OpDecorate %3 Binding 5
                (4 << 16) | 71, 3, 34, 0,      // OpDecorate %3 DescriptorSet 0
                (4 << 16) | 43, 1, 2, 0,       // OpConstant %1 %2 = 0
                (4 << 16) | 59, 9, 3, 2,       // OpVariable %9 %3 Uniform
                (4 << 16) | 61, 5, 4, 3,       // OpLoad %5 %4 = load(%3)
                (5 << 16) | 81, 1, 6, 4, 1,    // OpCompositeExtract %1 %6 = %4[1]
                (5 << 16) | 81, 1, 7, 4, 0,    // OpCompositeExtract %1 %7 = %4[0]
        };
        SpirvStateFoldPass.Result result = SpirvStateFoldPass.fold(words, 5, Set.of(1));
        assertEquals(1, result.stateLoads());
        assertEquals(1, result.foldedLoads());
        assertEquals(words.length - 1, result.words().length);
        assertEquals(1, countOpcode(result.words(), OP_COPY_OBJECT));
        assertEquals(1, countOpcode(result.words(), 81));
        // The surviving extract is the member-0 one (result id 7).
        int i = 5;
        boolean sawSurvivor = false;
        while (i < result.words().length) {
            int wc = (result.words()[i] >>> 16) & 0xFFFF;
            int op = result.words()[i] & 0xFFFF;
            if (op == 81) {
                assertEquals(7, result.words()[i + 2]);
                assertEquals(0, result.words()[i + 4]);
                sawSurvivor = true;
            }
            if (op == OP_COPY_OBJECT) {
                assertEquals(6, result.words()[i + 2]);
                assertEquals(2, result.words()[i + 3]);
            }
            i += wc;
        }
        assertTrue(sawSurvivor);
    }

    @Test
    void wrongBindingLeavesModuleUntouched() {
        int[] orig = compileFragment(STATE_GLSL);
        SpirvStateFoldPass.Result result = SpirvStateFoldPass.fold(orig, 9, Set.of(1, 2, 3));
        assertEquals(0, result.foldedLoads());
        assertSame(orig, result.words());
    }

    @Test
    void emptyMemberSetLeavesModuleUntouched() {
        int[] orig = compileFragment(STATE_GLSL);
        SpirvStateFoldPass.Result result = SpirvStateFoldPass.fold(orig, 5, Set.of());
        assertEquals(0, result.foldedLoads());
        assertSame(orig, result.words());
    }
}
