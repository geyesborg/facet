package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.PackStateBucket;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Folded-variant ordinals (#4614 slice 1, machinery only): two buckets
 * whose folds are content-equal share one ordinal and one canonical array,
 * so pipeline identity can follow the folded words instead of the bucket
 * number. Base words are ordinal 0; blockless and zero-fold programs stay
 * there; unregistered programs resolve to null exactly as
 * {@link PackStateVariants#wordsFor} does; re-registration restarts the
 * ordinal table from the new base. No creation seat reads the ordinal yet.
 */
class PackStateVariantOrdinalContractTest {

    private static final String BLOCKLESS =
            "#version 450\nlayout(location = 0) out vec4 o;\nvoid main() { o = vec4(1.0); }";

    // Loads only nightVision of the foldable fields, so buckets that differ
    // only in rain/wetness/thunder/water fold to identical words, while a
    // night-vision bucket must keep the live load. The max(..., 0.0) pins a
    // float zero constant into the module, as in PackStateVariantsTest.
    private static final String NIGHT_VISION_ONLY_GLSL = """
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
                float night = max(nightVision, 0.0) * 0.5;
                outColor = vec4(night + frameTime);
            }
            """;

    private static int[] compileFragment(String glsl) {
        byte[] bytes = ModShaderCompiler.compile(glsl, false);
        assertNotNull(bytes, "shaderc compile must succeed");
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    private static void assumeFoldable(String glsl, int[] base, int bucket) {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                glsl, PackStateBucket.zeroFoldFields(bucket));
        assertNotNull(target);
        assumeTrue(SpirvStateFoldPass.fold(base, target.binding(), target.memberIndices())
                        .foldedLoads() > 0,
                "local shaderc emission form has no foldable access-chain loads");
    }

    @Test
    void bucketsFoldingToEqualWordsShareOrdinalAndArray() {
        int[] base = compileFragment(NIGHT_VISION_ONLY_GLSL);
        PackStateVariants variants = new PackStateVariants();
        variants.register("composite", base, NIGHT_VISION_ONLY_GLSL);

        PackStateVariants.Variant clear =
                variants.resolve("composite", PackStateBucket.CLEAR);
        PackStateVariants.Variant rain =
                variants.resolve("composite", PackStateBucket.RAIN
                        | PackStateBucket.WETNESS | PackStateBucket.THUNDER
                        | PackStateBucket.EYE_IN_WATER);
        assertNotNull(clear);
        assertNotNull(rain);
        assertArrayEquals(clear.words(), rain.words(),
                "the program loads none of the fields that changed");
        assertEquals(clear.ordinal(), rain.ordinal(),
                "content-equal folds must share one ordinal");
        assertSame(clear.words(), rain.words(),
                "content-equal folds must share the canonical array");
        assertSame(clear, variants.resolve("composite", PackStateBucket.CLEAR),
                "repeat ask returns the stored entry");
    }

    @Test
    void bucketKeepingALoadedFieldLiveGetsADifferentOrdinal() {
        int[] base = compileFragment(NIGHT_VISION_ONLY_GLSL);
        assumeFoldable(NIGHT_VISION_ONLY_GLSL, base, PackStateBucket.CLEAR);
        PackStateVariants variants = new PackStateVariants();
        variants.register("composite", base, NIGHT_VISION_ONLY_GLSL);

        PackStateVariants.Variant clear =
                variants.resolve("composite", PackStateBucket.CLEAR);
        PackStateVariants.Variant nightVision =
                variants.resolve("composite", PackStateBucket.NIGHT_VISION);
        assertNotNull(clear);
        assertNotNull(nightVision);
        assertNotEquals(clear.ordinal(), nightVision.ordinal(),
                "a bucket that keeps nightVision live folds different words");
        assertEquals(0, nightVision.ordinal(),
                "nothing folds for the night-vision bucket, so it is the base");
        assertSame(base, nightVision.words());
    }

    @Test
    void ordinalEqualityMatchesWordEqualityAcrossAllBuckets() {
        int[] base = compileFragment(NIGHT_VISION_ONLY_GLSL);
        PackStateVariants variants = new PackStateVariants();
        variants.register("composite", base, NIGHT_VISION_ONLY_GLSL);

        Map<Integer, int[]> wordsByOrdinal = new HashMap<>();
        for (int bucket = 0; bucket <= PackStateBucket.ALL; bucket++) {
            PackStateVariants.Variant variant = variants.resolve("composite", bucket);
            assertNotNull(variant);
            int[] seen = wordsByOrdinal.putIfAbsent(variant.ordinal(), variant.words());
            if (seen != null) {
                assertSame(seen, variant.words(),
                        "bucket " + bucket + " shares an ordinal but not the array");
            }
            for (Map.Entry<Integer, int[]> other : wordsByOrdinal.entrySet()) {
                if (other.getKey() != variant.ordinal()) {
                    assertNotEquals(0, Arrays.compare(other.getValue(), variant.words()),
                            "bucket " + bucket + " has different words under a new ordinal "
                                    + "but content-equal words under ordinal " + other.getKey());
                }
            }
        }
        assertEquals(wordsByOrdinal.size(), variants.distinctVariantCount("composite"));
        assertEquals(PackStateBucket.ALL + 1, variants.variantCount(),
                "every bucket still materializes its own entry");
    }

    @Test
    void blocklessAndUnregisteredStayAtTheBaseReading() {
        PackStateVariants variants = new PackStateVariants();
        assertNull(variants.resolve("nope", PackStateBucket.CLEAR),
                "unregistered resolves to null, mirroring wordsFor");
        assertEquals(0, variants.distinctVariantCount("nope"));

        int[] base = {0x07230203, 1};
        variants.register("final", base, BLOCKLESS);
        PackStateVariants.Variant clear = variants.resolve("final", PackStateBucket.CLEAR);
        PackStateVariants.Variant rain = variants.resolve("final", PackStateBucket.RAIN);
        assertNotNull(clear);
        assertNotNull(rain);
        assertEquals(0, clear.ordinal());
        assertEquals(0, rain.ordinal());
        assertSame(base, clear.words());
        assertSame(base, rain.words());
        assertEquals(1, variants.distinctVariantCount("final"),
                "only the base ordinal exists for a blockless program");
    }

    @Test
    void reregisterRestartsOrdinalsFromTheNewBase() {
        int[] first = compileFragment(NIGHT_VISION_ONLY_GLSL);
        assumeFoldable(NIGHT_VISION_ONLY_GLSL, first, PackStateBucket.CLEAR);
        PackStateVariants variants = new PackStateVariants();
        variants.register("pass:composite", first, NIGHT_VISION_ONLY_GLSL);
        PackStateVariants.Variant folded =
                variants.resolve("pass:composite", PackStateBucket.CLEAR);
        assertNotNull(folded);
        assertNotEquals(0, folded.ordinal(), "the clear fold is not the base");

        int[] second = {0x07230203, 2};
        variants.register("pass:composite", second, BLOCKLESS);
        assertEquals(1, variants.distinctVariantCount("pass:composite"),
                "re-registration drops the old distinct table with the variants");
        PackStateVariants.Variant after =
                variants.resolve("pass:composite", PackStateBucket.CLEAR);
        assertNotNull(after);
        assertEquals(0, after.ordinal(), "ordinal meanings restart from the new base");
        assertSame(second, after.words());

        variants.register(null, new int[]{3}, BLOCKLESS);
        variants.register("pass:composite", null, BLOCKLESS);
        assertSame(second, variants.resolve("pass:composite", PackStateBucket.CLEAR).words(),
                "a refused registration must not drop the live ordinal table");
    }
}
