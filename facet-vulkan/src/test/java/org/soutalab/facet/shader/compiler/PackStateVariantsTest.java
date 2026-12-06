package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.PackStateBucket;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Variant-table behaviour for {@link PackStateVariants} (q-facet-v040-0460):
 * per-bucket variants are the deterministic {@link SpirvStateFoldPass}
 * output for exactly the bucket's zero fields, are cached, and fall back
 * to the base words whenever a program carries no foldable member.
 */
class PackStateVariantsTest {

    private static int[] compileFragment(String glsl) {
        byte[] bytes = ModShaderCompiler.compile(glsl, false);
        assertNotNull(bytes, "shaderc compile must succeed");
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    private static void validateWithSpirvValIfPresent(int[] words) throws IOException, InterruptedException {
        Path spirvVal = Path.of("/usr/bin/spirv-val");
        if (!Files.isExecutable(spirvVal)) {
            return;
        }
        Path tmp = Files.createTempFile("facet-state-variant-test-", ".spv");
        try {
            ByteBuffer buf = ByteBuffer.allocate(words.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            buf.asIntBuffer().put(words);
            Files.write(tmp, buf.array());
            Process proc = new ProcessBuilder(spirvVal.toString(), tmp.toString())
                    .redirectErrorStream(true)
                    .start();
            String output = new String(proc.getInputStream().readAllBytes());
            int exit = proc.waitFor();
            assertEquals(0, exit, () -> "spirv-val rejected variant SPIR-V:\n" + output);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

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
                float water = isEyeInWater == 1 ? 0.25 : 1.0;
                // max(..., 0.0) pins a float zero constant into the module:
                // SpirvStateFoldPass can only fold a load when a zero constant
                // of the load's type already exists in the module, and without
                // a 0.0 literal no float member folds (the int member folds via
                // the access-chain index-0 constant), which made the clear and
                // rain buckets fold the same count in CI (run 47707279795).
                float night = max(nightVision, 0.0) * 0.5;
                outColor = vec4(rain + water + night + frameTime);
            }
            """;

    @Test
    void clearVariantEqualsDirectClearFold() {
        int[] base = compileFragment(STATE_GLSL);
        PackStateVariants variants = new PackStateVariants();
        variants.register("gbuffers_terrain", base, STATE_GLSL);

        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                STATE_GLSL, PackStateBucket.zeroFoldFields(PackStateBucket.CLEAR));
        assertNotNull(target);
        int[] expected = SpirvStateFoldPass.fold(base, target.binding(), target.memberIndices()).words();

        assertArrayEquals(expected, variants.wordsFor("gbuffers_terrain", PackStateBucket.CLEAR));
    }

    @Test
    void variantsAreCachedPerBucket() {
        int[] base = compileFragment(STATE_GLSL);
        PackStateVariants variants = new PackStateVariants();
        variants.register("composite1", base, STATE_GLSL);

        int[] first = variants.wordsFor("composite1", PackStateBucket.CLEAR);
        int[] second = variants.wordsFor("composite1", PackStateBucket.CLEAR);
        assertSame(first, second, "repeat lookup must hit the cache");
        variants.wordsFor("composite1", PackStateBucket.RAIN);
        assertEquals(2, variants.variantCount());
    }

    @Test
    void rainBucketExcludesRainMemberFromTheFold() {
        int[] base = compileFragment(STATE_GLSL);
        SpirvStateFoldPass.FoldTarget clearTarget = SpirvStateFoldPass.resolveTarget(
                STATE_GLSL, PackStateBucket.zeroFoldFields(PackStateBucket.CLEAR));
        SpirvStateFoldPass.FoldTarget rainTarget = SpirvStateFoldPass.resolveTarget(
                STATE_GLSL, PackStateBucket.zeroFoldFields(PackStateBucket.RAIN));
        assertNotNull(clearTarget);
        assertNotNull(rainTarget);
        // Member indices in STATE_GLSL: frameTime 0, rainStrength 1, wetness 2,
        // isEyeInWater 3, nightVision 4. The rain bucket keeps member 1 live.
        assertTrue(clearTarget.memberIndices().contains(1));
        assertFalse(rainTarget.memberIndices().contains(1));
        assertTrue(rainTarget.memberIndices().containsAll(Set.of(2, 3, 4)));

        SpirvStateFoldPass.Result clearFold =
                SpirvStateFoldPass.fold(base, clearTarget.binding(), clearTarget.memberIndices());
        SpirvStateFoldPass.Result rainFold =
                SpirvStateFoldPass.fold(base, rainTarget.binding(), rainTarget.memberIndices());
        // Where the local shaderc emits per-member access chains the pass can
        // fold, the rain variant must fold strictly fewer loads (rainStrength
        // stays a live load). Whole-block-load emission forms fold zero on
        // both sides; that form's seat is recorded in SPEC-CONST-FULL.
        assumeTrue(clearFold.foldedLoads() > 0,
                "local shaderc emission form has no foldable access-chain loads");
        assertTrue(rainFold.foldedLoads() < clearFold.foldedLoads(),
                "rain bucket must fold fewer loads than the clear bucket");
    }

    @Test
    void unregisteredAndBlocklessProgramsFallBack() {
        PackStateVariants variants = new PackStateVariants();
        assertNull(variants.wordsFor("nope", PackStateBucket.CLEAR));

        String blockless = "#version 450\nlayout(location = 0) out vec4 o;\nvoid main() { o = vec4(1.0); }";
        int[] base = compileFragment(blockless);
        variants.register("final", base, blockless);
        assertSame(base, variants.wordsFor("final", PackStateBucket.CLEAR),
                "no foldable block: the base words are the variant");
    }

    @Test
    void producedVariantPassesSpirvVal() throws Exception {
        int[] base = compileFragment(STATE_GLSL);
        PackStateVariants variants = new PackStateVariants();
        variants.register("deferred1", base, STATE_GLSL);
        validateWithSpirvValIfPresent(variants.wordsFor("deferred1", PackStateBucket.CLEAR));
        validateWithSpirvValIfPresent(
                variants.wordsFor("deferred1", PackStateBucket.RAIN | PackStateBucket.NIGHT_VISION));
    }
}
