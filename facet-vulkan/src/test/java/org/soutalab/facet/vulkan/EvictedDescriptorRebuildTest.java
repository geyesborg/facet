package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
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
 * The draw-side eviction guard in {@code drawPendingImmediate}.
 * <p>
 * The descriptor rebuild guard keyed on {@code prepared.textureKey} cannot see a set that died with its key
 * unchanged: misses on other textures evict the entry, the set is retired, and the completion-gated free
 * (audit D2) returns it to its pool without counting a still-queued group's unrecorded use, so the flush
 * binds a freed set and the driver faults inside {@code vkCmdBindDescriptorSets} - the flush-boundary crash
 * a reporter's pack reproduces through Xaero's raw framebuffer registration.
 * <p>
 * Execution split ({@code docs/test-contracts.md}): the pipeline cache query
 * ({@link VulkanImmediateTextureRecordsPipeline#facet$setStillCached(long, long)}), the recorder's
 * cross-family eviction query ({@link Lane2ImmediateRecorder#facet$siblingSetEvicted(PreparedImmediate, VulkanGlTexture)}),
 * and the dedicated eviction-rebuild counter ({@link ImmediateStatistics#noteEvictedSetDescriptorsRebuilt()})
 * are executed directly below. Only the wiring inside {@code drawPendingImmediate} itself (which binds
 * pipelines and descriptor sets on a live frame command buffer) remains as a documented structural exception.
 */
class EvictedDescriptorRebuildTest {

    // -- executed behavioural contracts -----------------------------------------

    @Test
    void stillCachedIsAnsweredFromTheCacheMap() throws Exception {
        Long2LongOpenHashMap cache = new Long2LongOpenHashMap();
        VulkanImmediateTextureRecordsPipeline pipeline = texturePipeline(false, cache);

        long key = 0x1234_5678L;
        long originalSet = 1001L;
        long replacementSet = 1002L;

        assertFalse(pipeline.facet$setStillCached(0L, key),
                "a null descriptor handle (0L) is never treated as cached even when the map default is 0L");
        assertFalse(pipeline.facet$setStillCached(originalSet, key),
                "an absent key is not cached");

        cache.put(key, originalSet);
        assertTrue(pipeline.facet$setStillCached(originalSet, key),
                "the cached set for its key answers still-cached");
        assertFalse(pipeline.facet$setStillCached(replacementSet, key),
                "a different handle under the same key does not match the cached set");

        cache.put(key, replacementSet);
        assertFalse(pipeline.facet$setStillCached(originalSet, key),
                "once a key misses and caches a replacement set, the retired set is no longer cached");
        assertTrue(pipeline.facet$setStillCached(replacementSet, key),
                "the replacement set is now the cached one");

        cache.remove(key);
        assertFalse(pipeline.facet$setStillCached(replacementSet, key),
                "an evicted key answers false");
    }

    @Test
    void siblingSetEvictedEvaluatesUnlitAndLitTexturedPipelinesUnderTheirOwnKeying() throws Exception {
        VulkanGlTexture texture = texture(0x1111L, 1L);
        VulkanGlTexture lightmap = texture(0x2222L, 1L);
        Lane2ImmediateRecorder recorder = recorderWithLightmap(lightmap);

        // Unlit textured pipeline: keyed by texture.key() alone.
        Long2LongOpenHashMap unlitCache = new Long2LongOpenHashMap();
        VulkanImmediateTextureRecordsPipeline unlit = texturePipeline(false, unlitCache);
        PreparedImmediate unlitPrepared = new PreparedImmediate(unlit, 500L, texture.key());
        unlitCache.put(texture.key(), 500L);
        assertFalse(recorder.facet$siblingSetEvicted(unlitPrepared, texture),
                "unlit textured set still present under texture.key() is not evicted");
        unlitCache.put(texture.key(), 501L);
        assertTrue(recorder.facet$siblingSetEvicted(unlitPrepared, texture),
                "unlit textured set superseded by a replacement set is evicted");
        unlitCache.remove(texture.key());
        assertTrue(recorder.facet$siblingSetEvicted(unlitPrepared, texture),
                "unlit textured set evicted with texture.key() unchanged reports evicted");

        // Lit textured pipeline (R-383): keyed by (texture.key() * 31L) + lightmap.key().
        Long2LongOpenHashMap litCache = new Long2LongOpenHashMap();
        VulkanImmediateTextureRecordsPipeline lit = texturePipeline(true, litCache);
        PreparedImmediate litPrepared = new PreparedImmediate(lit, 600L, texture.key());
        long pairKey = (texture.key() * 31L) + lightmap.key();

        litCache.put(texture.key(), 600L);
        assertTrue(recorder.facet$siblingSetEvicted(litPrepared, texture),
                "lit textured pipeline must query the (texture, lightmap) pair key, not the plain texture key");

        litCache.put(pairKey, 600L);
        assertFalse(recorder.facet$siblingSetEvicted(litPrepared, texture),
                "lit textured set present under its live pair key is not evicted");

        // Refreshing the lightmap moves lightmap.key(), invalidating the old pair key.
        setField(recorder, "lightmapTexture", texture(0x2222L, 2L));
        assertTrue(recorder.facet$siblingSetEvicted(litPrepared, texture),
                "a lightmap generation bump invalidates the old pair key and triggers eviction rebuild");
    }

    @Test
    void siblingSetEvictedEvaluatesItemBlockParticleAndNonTexturedPipelines() throws Exception {
        VulkanGlTexture texture = texture(0x3333L, 1L);
        VulkanGlTexture lightmap = texture(0x4444L, 1L);
        Lane2ImmediateRecorder recorder = recorderWithLightmap(lightmap);
        long pairKey = (texture.key() * 31L) + lightmap.key();

        // Unlit item pipeline: plain key.
        Long2LongOpenHashMap unlitItemCache = new Long2LongOpenHashMap();
        VulkanImmediateItemRecordsPipeline unlitItem = itemPipeline(false, unlitItemCache);
        PreparedImmediate unlitItemPrepared = new PreparedImmediate(unlitItem, 700L, texture.key());
        unlitItemCache.put(texture.key(), 700L);
        assertFalse(recorder.facet$siblingSetEvicted(unlitItemPrepared, texture));
        unlitItemCache.remove(texture.key());
        assertTrue(recorder.facet$siblingSetEvicted(unlitItemPrepared, texture));

        // Lit item pipeline: pair key.
        Long2LongOpenHashMap litItemCache = new Long2LongOpenHashMap();
        VulkanImmediateItemRecordsPipeline litItem = itemPipeline(true, litItemCache);
        PreparedImmediate litItemPrepared = new PreparedImmediate(litItem, 710L, texture.key());
        litItemCache.put(pairKey, 710L);
        assertFalse(recorder.facet$siblingSetEvicted(litItemPrepared, texture));
        litItemCache.remove(pairKey);
        assertTrue(recorder.facet$siblingSetEvicted(litItemPrepared, texture));

        // Block pipeline: pair key.
        Long2LongOpenHashMap blockCache = new Long2LongOpenHashMap();
        VulkanImmediateBlockRecordsPipeline block = TestInstances.allocate(VulkanImmediateBlockRecordsPipeline.class);
        setField(block, "setsByTextureView", blockCache);
        PreparedImmediate blockPrepared = new PreparedImmediate(block, 720L, texture.key());
        blockCache.put(pairKey, 720L);
        assertFalse(recorder.facet$siblingSetEvicted(blockPrepared, texture));
        blockCache.remove(pairKey);
        assertTrue(recorder.facet$siblingSetEvicted(blockPrepared, texture));

        // Particle pipeline: pair key.
        Long2LongOpenHashMap particleCache = new Long2LongOpenHashMap();
        VulkanImmediateParticleRecordsPipeline particle =
                TestInstances.allocate(VulkanImmediateParticleRecordsPipeline.class);
        setField(particle, "setsByTextureView", particleCache);
        PreparedImmediate particlePrepared = new PreparedImmediate(particle, 730L, texture.key());
        particleCache.put(pairKey, 730L);
        assertFalse(recorder.facet$siblingSetEvicted(particlePrepared, texture));
        particleCache.remove(pairKey);
        assertTrue(recorder.facet$siblingSetEvicted(particlePrepared, texture));

        // Non-textured pipeline: never reports evicted.
        PreparedImmediate untextured = new PreparedImmediate(new Object(), 740L, texture.key());
        assertFalse(recorder.facet$siblingSetEvicted(untextured, texture),
                "non-textured pipelines do not participate in descriptor cache eviction");
    }

    @Test
    void evictedRebuildCounterIsTrackedIndependentlyOfStaleRebuildCounter() {
        ImmediateStatistics stats = new ImmediateStatistics();
        assertEquals(0L, stats.staleGroupDescriptorsRebuilt());
        assertEquals(0L, stats.evictedSetDescriptorsRebuilt());

        // Moved-key rebuild bumps only the general stale-rebuild counter.
        stats.noteStaleGroupDescriptorsRebuilt();
        assertEquals(1L, stats.staleGroupDescriptorsRebuilt());
        assertEquals(0L, stats.evictedSetDescriptorsRebuilt());

        // Eviction-path rebuild bumps both the general counter and the dedicated eviction counter.
        stats.noteStaleGroupDescriptorsRebuilt();
        stats.noteEvictedSetDescriptorsRebuilt();
        assertEquals(2L, stats.staleGroupDescriptorsRebuilt());
        assertEquals(1L, stats.evictedSetDescriptorsRebuilt());
    }

    // -- structural wiring exceptions (docs/test-contracts.md) ------------------

    /**
     * Structural exception ({@code docs/test-contracts.md}): {@code drawPendingImmediate} records
     * Vulkan draw commands into a live frame command buffer, so the loop body itself cannot run
     * without a device. The eviction query it delegates to ({@code facet$siblingSetEvicted}) is
     * executed above; this pin only certifies the loop's wiring into the rebuild branch.
     */
    @Test
    void drawLoopAdmitsTheEvictedCaseToTheRebuildBranch() throws IOException {
        String source = backendSource();
        int evicted = source.indexOf("boolean evicted = !forced && currentTexture != null");
        assertTrue(evicted >= 0, "the draw loop computes the eviction case");
        int query = source.indexOf("facet$siblingSetEvicted(prepared, currentTexture)", evicted);
        assertTrue(query > evicted, "the eviction case consults the shared still-cached query");
        int branch = source.indexOf(
                "if (currentTexture != null && (forced || evicted || currentTexture.key() != prepared.textureKey))",
                query);
        assertTrue(branch > query, "the eviction case is admitted to the rebuild branch beside the moved-key case");
    }

    /**
     * Structural exception ({@code docs/test-contracts.md}): pins that the device-bound draw-loop
     * rebuild-success block invokes the dedicated eviction counter executed above.
     */
    @Test
    void anEvictedRebuildIsCountedSeparately() throws IOException {
        String source = backendSource();
        int rebuilt = source.indexOf("if (rebuilt != 0L) {");
        assertTrue(rebuilt >= 0, "the rebuild success block is present");
        int counted = source.indexOf("this.immediateStatistics.noteEvictedSetDescriptorsRebuilt();", rebuilt);
        assertTrue(counted > rebuilt, "a successful rebuild on the eviction path raises the dedicated counter");
    }

    // -- test helpers -----------------------------------------------------------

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

    private static Lane2ImmediateRecorder recorderWithLightmap(VulkanGlTexture lightmap) throws Exception {
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        setField(recorder, "lightmapTexture", lightmap);
        return recorder;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String backendSource() throws IOException {
        return Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"));
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
