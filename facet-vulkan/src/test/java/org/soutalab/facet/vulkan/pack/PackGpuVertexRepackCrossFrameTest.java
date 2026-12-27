/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.util.HashMap;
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

    private static PackGpuVertexRepack.DedupKey spanKey(long address, int length) {
        return PackGpuVertexRepack.DedupKey.spanKey(42, length, 1, 4, 7, -1, 99,
                List.of(new PackVertexRepack.Attribute(
                        "iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0)),
                new float[]{1f, 1f, 1f, 1f}, null, null, address);
    }

    private static byte[] pattern(int seed, int length) {
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (seed * 31 + i * 7 + 3);
        }
        return bytes;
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
    void changedGenerationReusesPingPongMapsAndCapacity() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        Map<PackGpuVertexRepack.DedupKey, PackGpuVertexRepack.PreparedDraw> gen1 = new HashMap<>();
        byte[][] gen1Bytes = new byte[96][];
        for (int i = 0; i < gen1Bytes.length; i++) {
            gen1Bytes[i] = pattern(i, 32);
            gen1.put(key(gen1Bytes[i]), draw(BUFFER_A, i * 64L, 64));
        }
        cache.commitGeneration(gen1, 6144L, BUFFER_A, CAPACITY);
        Object map1 = cache.retainedMapForTest();
        int cap1 = cache.retainedTableCapacityForTest();
        assertSame(map1, cache.retainedMapForTest());
        assertTrue(cap1 >= gen1.size(), "capacity " + cap1);
        for (int i = 0; i < gen1Bytes.length; i++) {
            var hit = cache.lookup(key(gen1Bytes[i]), BUFFER_A);
            assertNotNull(hit, "gen1 key " + i);
            assertEquals(i * 64L, hit.offset());
        }

        Map<PackGpuVertexRepack.DedupKey, PackGpuVertexRepack.PreparedDraw> gen2 = new HashMap<>();
        byte[][] gen2Bytes = new byte[40][];
        for (int i = 0; i < gen2Bytes.length; i++) {
            gen2Bytes[i] = pattern(200 + i, 32);
            gen2.put(key(gen2Bytes[i]), draw(BUFFER_A, 1000L + i * 128L, 64));
        }
        cache.commitGeneration(gen2, 8000L, BUFFER_A, CAPACITY);
        Object map2 = cache.retainedMapForTest();
        assertNotSame(map1, map2);
        assertSame(map2, cache.retainedMapForTest());
        for (byte[] oldBytes : gen1Bytes) {
            assertNull(cache.lookup(key(oldBytes), BUFFER_A));
        }
        for (int i = 0; i < gen2Bytes.length; i++) {
            var hit = cache.lookup(key(gen2Bytes[i]), BUFFER_A);
            assertNotNull(hit, "gen2 key " + i);
            assertEquals(1000L + i * 128L, hit.offset());
        }

        Map<PackGpuVertexRepack.DedupKey, PackGpuVertexRepack.PreparedDraw> gen3 = new HashMap<>();
        byte[][] gen3Bytes = new byte[3][];
        for (int i = 0; i < gen3Bytes.length; i++) {
            gen3Bytes[i] = pattern(400 + i, 32);
            gen3.put(key(gen3Bytes[i]), draw(BUFFER_A, i * 16L, 64));
        }
        cache.commitGeneration(gen3, 1000L, BUFFER_A, CAPACITY);
        assertSame(map1, cache.retainedMapForTest());
        assertEquals(cap1, cache.retainedTableCapacityForTest());
        for (byte[] oldBytes : gen2Bytes) {
            assertNull(cache.lookup(key(oldBytes), BUFFER_A));
        }
        for (int i = 0; i < gen3Bytes.length; i++) {
            var hit = cache.lookup(key(gen3Bytes[i]), BUFFER_A);
            assertNotNull(hit, "gen3 key " + i);
            assertEquals(i * 16L, hit.offset());
        }
    }

    @Test
    void unchangedGenerationKeepsMapAndExposedEntriesImmutable() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] bytes = pattern(7, 24);
        cache.commitGeneration(Map.of(key(bytes), draw(BUFFER_A, 0L, 128)),
                4096L, BUFFER_A, CAPACITY);
        Object mapBefore = cache.retainedMapForTest();
        var entryBefore = cache.lookupEntry(key(bytes.clone()), BUFFER_A);
        assertNotNull(entryBefore);

        // Same logical generation (fresh equal key/draw objects): the early return
        // must leave the retained table instance and entry untouched.
        cache.commitGeneration(Map.of(key(bytes.clone()), draw(BUFFER_A, 0L, 128)),
                4096L, BUFFER_A, CAPACITY);
        assertSame(mapBefore, cache.retainedMapForTest());
        assertEquals(1L, cache.retentionClones());
        assertSame(entryBefore, cache.lookupEntry(key(bytes.clone()), BUFFER_A));

        // A changed draw on the same exposed key replaces the map entry without
        // mutating the entry already handed out.
        var replacement = draw(BUFFER_A, 64L, 128);
        cache.commitGeneration(Map.of(key(bytes.clone()), replacement),
                4096L, BUFFER_A, CAPACITY);
        var replaced = cache.lookupEntry(key(bytes.clone()), BUFFER_A);
        assertNotNull(replaced);
        assertNotSame(entryBefore, replaced);
        assertSame(replacement, replaced.draw());
        assertEquals(0L, entryBefore.draw().offset());
    }

    @Test
    void changedGenerationPreservesRetainedOwnershipAcrossDroppedKeys() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] staticBytes = pattern(11, 32);
        byte[] dynamicBytes = pattern(22, 32);
        cache.commitGeneration(Map.of(key(staticBytes), draw(BUFFER_A, 0L, 64)),
                2048L, BUFFER_A, CAPACITY);
        var staticHit = cache.lookupEntry(key(staticBytes.clone()), BUFFER_A);
        assertNotNull(staticHit);
        byte[] retainedArrayRef = staticHit.ownedKey().bytes();

        byte[] originalDynamic = dynamicBytes.clone();
        cache.commitGeneration(
                Map.of(staticHit.ownedKey(), staticHit.draw(),
                        key(dynamicBytes), draw(BUFFER_A, 2048L, 64)),
                4096L, BUFFER_A, CAPACITY);
        assertEquals(2L, cache.retentionClones());
        assertSame(staticHit, cache.lookupEntry(key(staticBytes.clone()), BUFFER_A));
        assertSame(retainedArrayRef, staticHit.ownedKey().bytes());
        // Retained dynamic bytes must not alias the capture array.
        dynamicBytes[0] ^= 0x5A;
        assertNotNull(cache.lookup(key(originalDynamic), BUFFER_A));
        assertNull(cache.lookup(key(dynamicBytes), BUFFER_A));

        // Dropping the exposed entry must leave the externally held entry intact
        // while the never-exposed dynamic entry can be recycled.
        byte[] otherBytes = pattern(33, 32);
        cache.commitGeneration(Map.of(key(otherBytes), draw(BUFFER_A, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);
        assertSame(retainedArrayRef, staticHit.ownedKey().bytes());
        assertEquals(0L, staticHit.draw().offset());
        assertArrayEquals(staticBytes, retainedArrayRef);
        assertNull(cache.lookup(key(staticBytes.clone()), BUFFER_A));
        assertNull(cache.lookup(key(originalDynamic), BUFFER_A));
        assertNotNull(cache.lookup(key(otherBytes), BUFFER_A));
    }

    @Test
    void recycledRetainedKeysCopyHeapAndMaterializeSpanBytes() {
        var cache = new PackGpuVertexRepack.CrossFrameCache();
        byte[] first = pattern(51, 64);
        cache.commitGeneration(Map.of(key(first), draw(BUFFER_A, 0L, 64)),
                1024L, BUFFER_A, CAPACITY);

        byte[] second = pattern(52, 64);
        byte[] secondOriginal = second.clone();
        cache.commitGeneration(Map.of(key(second), draw(BUFFER_A, 1024L, 64)),
                2048L, BUFFER_A, CAPACITY);
        second[17] ^= 0x33;
        assertNotNull(cache.lookup(key(secondOriginal), BUFFER_A));
        assertNull(cache.lookup(key(second), BUFFER_A));

        byte[] third = pattern(53, 64);
        long address = MemoryUtil.nmemAlloc(third.length);
        MemoryUtil.memByteBuffer(address, third.length).put(third);
        try {
            cache.commitGeneration(Map.of(spanKey(address, third.length), draw(BUFFER_A, 2048L, 64)),
                    3072L, BUFFER_A, CAPACITY);
            // Overwrite/free-stand-in: the retained key must already own its bytes.
            MemoryUtil.memByteBuffer(address, third.length).put(new byte[third.length]);
            var hit = cache.lookup(key(third), BUFFER_A);
            assertNotNull(hit);
            assertEquals(2048L, hit.offset());
            assertNull(cache.lookup(key(secondOriginal), BUFFER_A));
            assertNull(cache.lookup(key(new byte[third.length]), BUFFER_A));
            var entry = cache.lookupEntry(key(third.clone()), BUFFER_A);
            assertNotNull(entry);
            assertArrayEquals(third, entry.ownedKey().bytes());
        } finally {
            MemoryUtil.nmemFree(address);
        }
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
