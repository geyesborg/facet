package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-383: a lit textured pipeline's descriptor sets live under the (texture, lightmap) pair key,
 * but three seats outside the prepare branch keyed the textured family by the plain texture key
 * alone - the drain's eviction query, the drain's rebuild, and the batch path's captured binding
 * (its cache key and its rebuild).
 * <p>
 * Execution tests exercise the real {@link Lane2ImmediateRecorder} methods:
 * <ul>
 *   <li>{@code facet$batchTextureCacheKey(Object, PreparedImmediate, int)} returns the plain
 *   texture key for unlit texture and item twins and the {@code (key * 31) + lightmap.key()}
 *   pair form for lit twins - falling back to {@code prepared.textureKey} when the registry
 *   has no image for the slot, and to {@code 0L} for the lightmap term when no lightmap is
 *   bound.</li>
 *   <li>{@code facet$siblingSetEvicted(PreparedImmediate, VulkanGlTexture)} queries a lit
 *   textured pipeline under the pair key and an unlit one under the texture key alone.</li>
 * </ul>
 * Structural exceptions remain per {@code docs/test-contracts.md} for device-bound seats:
 * the drain's eviction branch inside {@code drawPendingImmediate} (binds pipelines and
 * descriptor sets on a live frame command buffer), and the rebuild seats whose
 * {@code descriptorSetFor} calls write descriptor sets on a live device.
 */
class LitTextureDescriptorLifecycleContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    // ---- Execution tests ----------------------------------------------------

    @Test
    @DisplayName("the batch cache key answers the plain texture key only for unlit texture and item twins")
    void batchCacheKeyAnswersPlainOnlyForUnlitTwins() throws Exception {
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);

        VulkanImmediateTextureRecordsPipeline unlitTexture = texturePipeline(false, new Long2LongOpenHashMap());
        PreparedImmediate unlitTexturePrepared = new PreparedImmediate(unlitTexture, 100L, 0xBEEFL);
        assertEquals(0xBEEFL, recorder.facet$batchTextureCacheKey(unlitTexture, unlitTexturePrepared, 3),
                "an unlit textured twin is keyed by the plain texture key (the registry is never consulted)");

        VulkanImmediateItemRecordsPipeline unlitItem = itemPipeline(false, new Long2LongOpenHashMap());
        PreparedImmediate unlitItemPrepared = new PreparedImmediate(unlitItem, 101L, 0xCAFEL);
        assertEquals(0xCAFEL, recorder.facet$batchTextureCacheKey(unlitItem, unlitItemPrepared, 3),
                "an unlit item twin is keyed by the plain texture key");
    }

    @Test
    @DisplayName("the batch cache key computes the pair form for lit twins, with texture and lightmap fallbacks")
    void batchCacheKeyComputesThePairFormForLitTwins() throws Exception {
        VulkanGlTexture lightmap = texture(0x2222L, 1L);
        Lane2ImmediateRecorder recorder = recorderWithRegistryAndLightmap(lightmap);

        VulkanImmediateTextureRecordsPipeline litTexture = texturePipeline(true, new Long2LongOpenHashMap());
        PreparedImmediate litPrepared = new PreparedImmediate(litTexture, 100L, 0xBEEFL);

        long expected = (0xBEEFL * 31L) + lightmap.key();
        assertEquals(expected, recorder.facet$batchTextureCacheKey(litTexture, litPrepared, 3),
                "a lit textured twin falls back to prepared.textureKey for the texture term"
                        + " when the registry holds no image for the slot, and adds the live lightmap key");

        VulkanImmediateItemRecordsPipeline litItem = itemPipeline(true, new Long2LongOpenHashMap());
        PreparedImmediate litItemPrepared = new PreparedImmediate(litItem, 101L, 0xBEEFL);
        assertEquals(expected, recorder.facet$batchTextureCacheKey(litItem, litItemPrepared, 3),
                "a lit item twin takes the same pair form");

        setField(recorder, "lightmapTexture", null);
        assertEquals(0xBEEFL * 31L, recorder.facet$batchTextureCacheKey(litTexture, litPrepared, 3),
                "with no lightmap bound the lightmap term is 0L");
    }

    @Test
    @DisplayName("the shared eviction query keys a lit textured pipeline by the pair, an unlit one by the texture")
    void evictionQueryKeysLitAndUnlitTexturedPipelinesUnderTheirOwnKeying() throws Exception {
        VulkanGlTexture texture = texture(0x1111L, 1L);
        VulkanGlTexture lightmap = texture(0x2222L, 1L);
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        setField(recorder, "lightmapTexture", lightmap);

        // Unlit textured pipeline: keyed by texture.key() alone.
        Long2LongOpenHashMap unlitCache = new Long2LongOpenHashMap();
        VulkanImmediateTextureRecordsPipeline unlit = texturePipeline(false, unlitCache);
        PreparedImmediate unlitPrepared = new PreparedImmediate(unlit, 500L, texture.key());
        unlitCache.put(texture.key(), 500L);
        assertFalse(recorder.facet$siblingSetEvicted(unlitPrepared, texture),
                "unlit textured set present under texture.key() is not evicted");
        unlitCache.remove(texture.key());
        assertTrue(recorder.facet$siblingSetEvicted(unlitPrepared, texture),
                "unlit textured set evicted with texture.key() unchanged reports evicted");

        // Lit textured pipeline: keyed by (texture.key() * 31L) + lightmap.key().
        Long2LongOpenHashMap litCache = new Long2LongOpenHashMap();
        VulkanImmediateTextureRecordsPipeline lit = texturePipeline(true, litCache);
        PreparedImmediate litPrepared = new PreparedImmediate(lit, 600L, texture.key());
        long pairKey = (texture.key() * 31L) + lightmap.key();

        litCache.put(texture.key(), 600L);
        assertTrue(recorder.facet$siblingSetEvicted(litPrepared, texture),
                "a lit pipeline's pair set is never stored under the plain key:"
                        + " presence there must not answer still-cached");

        litCache.put(pairKey, 600L);
        assertFalse(recorder.facet$siblingSetEvicted(litPrepared, texture),
                "lit textured set present under its live pair key is not evicted");
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) -----------

    /**
     * Structural exception: the drain loop binds pipelines and descriptor sets on a live frame
     * command buffer, so the wiring of the eviction question into the drain cannot execute on a
     * CPU-only harness. The shared query it must call is executed directly above; this pin
     * certifies the drain asks through it - and that the inline plain-key query, which a lit
     * pipeline's pair set can never answer true, stays gone.
     */
    @Test
    @DisplayName("structural: the drain asks every family through the one eviction query")
    void drainAsksEveryFamilyThroughTheOneEvictionQuery() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("&& facet$siblingSetEvicted(prepared, currentTexture);"),
                "the drain's eviction term is the shared query alone");
        assertFalse(recorder.contains("evictionPipeline.facet$setStillCached(prepared.descriptor, prepared.textureKey)"),
                "the inline plain-key eviction query against a textured pipeline is gone");
    }

    /**
     * Structural exception: the rebuild seats call {@code descriptorSetFor}, which writes
     * descriptor sets on a live device, so the lit-bit selection cannot execute on a CPU-only
     * harness. This pin certifies every rebuild of a lit textured set takes the pair form, in
     * both the drain and the batch binding.
     */
    @Test
    @DisplayName("structural: every lit textured rebuild takes the pair form")
    void litTexturedRebuildsTakeThePairForm() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains(
                        "rebuilt = texturePipeline.lit()\n"
                                + "                                    ? texturePipeline.descriptorSetFor(currentTexture, this.lightmapTexture)\n"
                                + "                                    : texturePipeline.descriptorSetFor(currentTexture);"),
                "the drain rebuilds a lit textured set with the pair call");
        assertTrue(recorder.contains(
                        "return value.lit() ? value.descriptorSetFor(current, lightmap)\n"
                                + "                        : value.descriptorSetFor(current);"),
                "BatchTextureBinding.facet$rebuild follows the textured twin's lit bit");
    }

    // ---- helpers -------------------------------------------------------------

    private static VulkanImmediateTextureRecordsPipeline texturePipeline(
            boolean lit, Long2LongOpenHashMap cache) throws Exception {
        VulkanImmediateTextureRecordsPipeline pipeline =
                TestInstances.allocate(VulkanImmediateTextureRecordsPipeline.class);
        setField(pipeline, "lit", lit);
        setField(pipeline, "setsByTextureView", cache);
        return pipeline;
    }

    private static VulkanImmediateItemRecordsPipeline itemPipeline(
            boolean lit, Long2LongOpenHashMap cache) throws Exception {
        VulkanImmediateItemRecordsPipeline pipeline =
                TestInstances.allocate(VulkanImmediateItemRecordsPipeline.class);
        setField(pipeline, "lit", lit);
        setField(pipeline, "setsByTextureView", cache);
        return pipeline;
    }

    private static VulkanGlTexture texture(long view, long generation) throws Exception {
        VulkanGlTexture texture = TestInstances.allocate(VulkanGlTexture.class);
        setField(texture, "view", view);
        setField(texture, "generation", generation);
        return texture;
    }

    /**
     * A recorder whose {@code owner.facet$registry()} answers an empty real registry: the
     * adapter delegates to its {@code copyReadSide}, whose {@code facet$registry()} returns
     * the pre-seeded {@code funnel.textureRegistry} without any device work.
     */
    private static Lane2ImmediateRecorder recorderWithRegistryAndLightmap(VulkanGlTexture lightmap)
            throws Exception {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        BackendDiagnostics reports = new BackendDiagnostics();
        FrameCoordinator frame = new FrameCoordinator(context, reports);
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(context, frame, reports);
        recorder.textureRegistry = new VulkanTextureRegistry(context);
        setField(recorder, "lightmapTexture", lightmap);

        VulkanBackendAdapter owner = TestInstances.allocate(VulkanBackendAdapter.class);
        PresentSwapchain present = new PresentSwapchain(frame, recorder);
        CopyReadSide copyReadSide = new CopyReadSide(frame, recorder, present);
        setField(owner, "copyReadSide", copyReadSide);
        setField(recorder, "owner", owner);
        return recorder;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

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
}
