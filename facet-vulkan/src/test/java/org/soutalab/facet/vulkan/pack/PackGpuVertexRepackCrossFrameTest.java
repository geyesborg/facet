/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cross-frame reuse retention rules for {@link PackGpuVertexRepack.CrossFrameCache}
 * (q-facet-v040-0447): byte-exact hits, append-after-retained layout, buffer
 * reallocation invalidation, and the half-capacity refresh bound.
 */
class PackGpuVertexRepackCrossFrameTest {

    private static final long BUFFER_A = 0xA000L;
    private static final long BUFFER_B = 0xB000L;
    private static final long CAPACITY = 1_000_000L;

    private static PackGpuVertexRepack.DedupKey key(byte[] bytes) {
        return new PackGpuVertexRepack.DedupKey(42, bytes.length, 1, 4, 7, -1, 99,
                List.of(new PackVertexRepack.Attribute(
                        "iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0)),
                new float[]{1f, 1f, 1f, 1f}, null, null, bytes);
    }

    private static PackGpuVertexRepack.PreparedDraw draw(long buffer, long offset, int expanded) {
        return new PackGpuVertexRepack.PreparedDraw(buffer, offset, expanded);
    }

    @Test
    void retainedSpanIsReusedAtSameOffsetOnNextGeneration() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = {1, 2, 3, 4, 5, 6, 7, 8};
        assertEquals(0L, cache.beginOffset(BUFFER_A, CAPACITY));
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 128)),
                4096L, BUFFER_A, CAPACITY);

        // Next generation: new writes must start after the retained region.
        assertEquals(4096L, cache.beginOffset(BUFFER_A, CAPACITY));
        PackGpuVertexRepack.PreparedDraw hit = cache.lookup(key(bytes.clone()), BUFFER_A);
        assertNotNull(hit);
        assertEquals(0L, hit.offset());
        assertEquals(128, hit.expandedVertexCount());
    }

    @Test
    void differentBytesMissEvenWithSameMetadata() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        cache.commitGeneration(Map.of(key(new byte[]{1, 2, 3}), draw(BUFFER_A, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);
        assertNull(cache.lookup(key(new byte[]{1, 2, 4}), BUFFER_A));
        assertNull(cache.lookup(key(new byte[]{1, 2, 3, 4}), BUFFER_A));
    }

    @Test
    void bufferReallocationInvalidatesRetention() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = {9, 9, 9, 9};
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);
        assertEquals(0L, cache.beginOffset(BUFFER_B, CAPACITY));
        assertNull(cache.lookup(key(bytes), BUFFER_B));
        assertEquals(0, cache.retainedEntries());
    }

    @Test
    void retainedRegionBeyondHalfCapacityForcesRefresh() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = {5, 6, 7};
        // A generation ending beyond half the capacity retains nothing.
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 64)),
                CAPACITY / 2L + 16L, BUFFER_A, CAPACITY);
        assertEquals(0, cache.retainedEntries());
        assertEquals(0L, cache.beginOffset(BUFFER_A, CAPACITY));

        // And a retained region that no longer fits the bound is dropped at begin.
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);
        assertEquals(0L, cache.beginOffset(BUFFER_A, 1500L));
        assertEquals(0, cache.retainedEntries());
    }

    @Test
    void retainedKeyOwnsItsBytesAgainstCaptureRecycling() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = {10, 20, 30, 40};
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);
        // Simulate the capture session recycling its array for a different draw.
        bytes[0] = 99;
        assertNotNull(cache.lookup(key(new byte[]{10, 20, 30, 40}), BUFFER_A));
        assertNull(cache.lookup(key(bytes), BUFFER_A));
    }

    @Test
    void spansFromAnotherBufferAreNotRetained() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = {3, 1, 4};
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_B, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);
        assertEquals(0, cache.retainedEntries());
    }

    @Test
    void steadyStateReusePerformsZeroAdditionalRetentionClones() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = {1, 2, 3, 4, 5, 6, 7, 8};
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 128)),
                4096L, BUFFER_A, CAPACITY);
        assertEquals(1L, cache.retentionClones());

        // Generation 2: hit via lookupEntry and commit the owned key -> 0 extra clones.
        PackGpuVertexRepack.CrossFrameCache.RetainedEntry hit =
                cache.lookupEntry(key(bytes.clone()), BUFFER_A);
        assertNotNull(hit);
        assertTrue(hit.ownedKey().owned());
        cache.commitGeneration(Map.of(hit.ownedKey(), hit.draw()),
                4096L, BUFFER_A, CAPACITY);
        assertEquals(1L, cache.retentionClones());

        // Generation 3: even a non-owned key matching an existing entry avoids re-cloning.
        cache.commitGeneration(Map.of(key(bytes.clone()), hit.draw()),
                4096L, BUFFER_A, CAPACITY);
        assertEquals(1L, cache.retentionClones());
    }

    @Test
    void mixedGenerationClonesOnlyNewlyDispatchedKeys() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] staticBytes = {11, 22, 33, 44};
        byte[] dynamicBytes = {55, 66, 77, 88};
        cache.commitGeneration(Map.of(key(staticBytes), draw(BUFFER_A, 0L, 64)),
                2048L, BUFFER_A, CAPACITY);
        assertEquals(1L, cache.retentionClones());

        PackGpuVertexRepack.CrossFrameCache.RetainedEntry hit =
                cache.lookupEntry(key(staticBytes.clone()), BUFFER_A);
        assertNotNull(hit);
        byte[] retainedArrayRef = hit.ownedKey().bytes();

        cache.commitGeneration(
                Map.of(hit.ownedKey(), hit.draw(),
                        key(dynamicBytes), draw(BUFFER_A, 2048L, 64)),
                4096L, BUFFER_A, CAPACITY);
        // Only the 1 new dynamic key is cloned; the static key keeps its owned array.
        assertEquals(2L, cache.retentionClones());
        PackGpuVertexRepack.CrossFrameCache.RetainedEntry hitAfter =
                cache.lookupEntry(key(staticBytes.clone()), BUFFER_A);
        assertNotNull(hitAfter);
        assertSame(retainedArrayRef, hitAfter.ownedKey().bytes());
    }

    @Test
    void requiredOutBytesSizesOnlyActualMisses() {
        // All draws hit cross-frame -> zero output growth required.
        assertEquals(0L, PackGpuVertexRepack.requiredOutBytes(8_000_000L, 0L, 12L));
        // Partial hits -> must preserve [0, reuseBase) and append missOutBytes.
        assertEquals(8_500_000L, PackGpuVertexRepack.requiredOutBytes(8_000_000L, 500_000L, 4L));
        // Zero hits -> [0, reuseBase) is reclaimed, so only missOutBytes is needed.
        assertEquals(500_000L, PackGpuVertexRepack.requiredOutBytes(8_000_000L, 500_000L, 0L));
    }
}
