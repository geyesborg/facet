package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-383: a lit textured pipeline's descriptor sets live under the (texture, lightmap) pair key,
 * but three seats outside the prepare branch still keyed the textured family by the plain
 * texture key alone - the drain's eviction query, the drain's rebuild, and the batch path's
 * captured binding (its cache key and its rebuild). A pair set is never stored under the plain
 * key, so a lit textured group (the painting, the fireballs, the fishing line) answered
 * "evicted" on every drain and was rebuilt with the one-texture call, which writes binding 0
 * alone; the rebuilt set was then bound under a layout that declares the light map at binding 1
 * - VUID-vkCmdDrawIndexed-None-08114 ("u_Lightmap ... has never been updated via
 * vkUpdateDescriptorSets()") in the load window, and light that arrived late, partially, or not
 * at all depending on the run (leg-r292-accept's anomaly: the same save's painting read black
 * 7.1, dim 35.8-45.8, or correct 87.7 across runs while terrain stayed stable).
 * <p>
 * What is pinned here is the wiring, in the house source-reading style (see
 * {@link Bh29NormalLitContractTest}): the eviction query is the one helper for every family,
 * asked under each cache's own keying, and every rebuild of a lit textured set takes the pair
 * form. What a frame does with the fixed wiring is a GPU leg's evidence, not this test's.
 */
class LitTextureDescriptorLifecycleContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    /**
     * The drain's eviction question is the one helper for every family: the inline plain-key
     * query against a textured pipeline - which a lit pipeline's pair set can never answer
     * true - is gone.
     */
    @Test
    void drainAsksEveryFamilyThroughTheOneEvictionQuery() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("&& facet$siblingSetEvicted(prepared, currentTexture);"),
                "the drain's eviction term is the shared query alone");
        assertFalse(recorder.contains("evictionPipeline.facet$setStillCached(prepared.descriptor, prepared.textureKey)"),
                "the inline plain-key eviction query against a textured pipeline is gone");
    }

    /** The shared query asks a lit textured pipeline under the pair key, an unlit one under the texture key. */
    @Test
    void evictionQueryKeysALitTexturedPipelineByThePair() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains(
                        "if (prepared.pipeline instanceof VulkanImmediateTextureRecordsPipeline texturePipeline) {\n"
                                + "            long cacheKey = texturePipeline.lit()\n"
                                + "                    ? (currentTexture.key() * 31L) + lightmapKey\n"
                                + "                    : currentTexture.key();\n"
                                + "            return !texturePipeline.facet$setStillCached(prepared.descriptor, cacheKey);"),
                "facet$siblingSetEvicted recomputes a lit textured pipeline's pair key");
    }

    /** The drain's rebuild follows the lit bit for a textured pipeline, as it already did for an item. */
    @Test
    void drainRebuildTakesThePairFormForALitTexturedPipeline() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains(
                        "rebuilt = texturePipeline.lit()\n"
                                + "                                    ? texturePipeline.descriptorSetFor(currentTexture, this.lightmapTexture)\n"
                                + "                                    : texturePipeline.descriptorSetFor(currentTexture);"),
                "the drain rebuilds a lit textured set with the pair call");
    }

    /** A batch binding's cache key is the plain texture key only for an unlit textured twin. */
    @Test
    void batchCacheKeyAnswersPlainOnlyForAnUnlitTexturedTwin() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains(
                        "if (twin instanceof VulkanImmediateTextureRecordsPipeline textureTwin && !textureTwin.lit()) {"),
                "facet$batchTextureCacheKey falls through to the pair key for a lit textured twin");
        assertFalse(recorder.contains(
                        "if (twin instanceof VulkanImmediateTextureRecordsPipeline) {\n"
                                + "            return prepared.textureKey;"),
                "the unconditional plain-key answer for the textured family is gone");
    }

    /** A batch binding's rebuild takes the pair form for a lit textured twin. */
    @Test
    void batchRebuildTakesThePairFormForALitTexturedTwin() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains(
                        "return value.lit() ? value.descriptorSetFor(current, lightmap)\n"
                                + "                        : value.descriptorSetFor(current);"),
                "BatchTextureBinding.facet$rebuild follows the textured twin's lit bit");
    }
}
