package org.soutalab.facet.vulkan.terrain.lane4;

import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.core.lod.LodTileDesc;
import org.soutalab.facet.vulkan.terrain.lane1.SlabRegion;
import org.soutalab.facet.vulkan.terrain.lane1.SlabSpace;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * Resident GPU tile store for Lane 4 (DESIGN-LANE4 §2.3, §2.4, §4.2):
 * manages all resident 12-byte {@link LodQuad} ranges inside a single independent {@link SlabSpace}
 * (1 BO: 32 MiB UMA default, 64 MiB extended) with 12-byte alignment and timeline-deferred frees.
 * Never shares or borrows from Lane 1's 448 MiB slabs (D-L4-1).
 */
public final class LodTileStore {

    private static final long QUAD_ALIGNMENT = LodQuad.BYTE_SIZE;

    private final SlabSpace slabSpace;
    private final SlabRegion slabRegion;
    private final int maxTiles;

    private long[] sortedKeys = new long[64];
    private LodTileDesc[] sortedDescs = new LodTileDesc[64];
    private long[] opaqueAllocSize = new long[64];
    private long[] transAllocSize = new long[64];
    /** Per-slot count of opaque quads with skyLight==0, blockLight==0 and the emissive
     * bit clear (item 3 dark-quad census, q-facet-v040-1079); parallel to sortedDescs. */
    private int[] darkOpaqueQuads = new int[64];
    private int count;

    private long generation;
    private long uploadCount;
    private long refusalCount;
    private long totalQuads;

    public LodTileStore(SlabSpace slabSpace, int maxTiles) {
        if (slabSpace == null) {
            throw new IllegalArgumentException("slabSpace must not be null");
        }
        if (maxTiles <= 0) {
            // A non-positive cap refuses every new tile in uploadTile
            // (count >= maxTiles from the start), so the store would sit
            // permanently empty with only refusalCount moving.
            throw new IllegalArgumentException("maxTiles must be positive, got " + maxTiles);
        }
        this.slabSpace = slabSpace;
        this.slabRegion = new SlabRegion(slabSpace.capacity());
        this.maxTiles = maxTiles;
    }

    /**
     * Uploads or replaces one LOD tile in the resident slab. If the geometry is empty, removes any
     * existing resident tile for that key. Returns {@code true} if resident (or removed cleanly),
     * {@code false} if refused due to slab or tile-cap exhaustion.
     */
    public synchronized boolean uploadTile(LodTileGeometryRaw raw, long releaseTimelineValue) {
        if (raw == null) {
            throw new IllegalArgumentException("raw tile geometry must not be null");
        }
        long key = raw.key();
        if (raw.isEmpty()) {
            removeTile(key, releaseTimelineValue);
            return true;
        }

        int existingIdx = Arrays.binarySearch(sortedKeys, 0, count, key);
        if (existingIdx < 0 && count >= maxTiles) {
            refusalCount++;
            return false;
        }

        // Validate the descriptor fields before allocating or copying, so a
        // refused tile cannot leak slab ranges that were never published.
        int lodAndFlags = LodTileDesc.packLodAndFlags(raw.lodLevel(), true, raw.nearOverlapMask16());
        int yBounds = LodTileDesc.packYBounds(raw.minY(), raw.maxY());

        long opBytes = (long) raw.opaqueQuadCount() * LodQuad.BYTE_SIZE;
        long trBytes = (long) raw.translucentQuadCount() * LodQuad.BYTE_SIZE;

        long opOffset = 0L;
        long trOffset = 0L;

        if (opBytes > 0L) {
            opOffset = slabRegion.allocate(opBytes, QUAD_ALIGNMENT);
            if (opOffset < 0L) {
                refusalCount++;
                return false;
            }
        }
        if (trBytes > 0L) {
            trOffset = slabRegion.allocate(trBytes, QUAD_ALIGNMENT);
            if (trOffset < 0L) {
                if (opBytes > 0L) {
                    // Never published (the tile was refused before any write
                    // or descriptor named the range): free at once.
                    slabRegion.releaseImmediate(opOffset, opBytes);
                }
                refusalCount++;
                return false;
            }
        }

        // Write quads directly to mapped slab memory (zero-copy on UMA_ZERO_COPY / DGPU_REBAR)
        if (opBytes > 0L) {
            copyIntWords(slabSpace.segment(opOffset, opBytes), raw.opaqueWords(), raw.opaqueQuadCount() * 3);
        }
        if (trBytes > 0L) {
            copyIntWords(slabSpace.segment(trOffset, trBytes), raw.translucentWords(), raw.translucentQuadCount() * 3);
        }

        int darkQuads = countDarkOpaqueQuads(raw.opaqueWords(), raw.opaqueQuadCount());

        LodTileDesc desc = new LodTileDesc(
                raw.tileOriginX(), raw.tileOriginY(), raw.tileOriginZ(),
                lodAndFlags,
                opOffset, trOffset,
                raw.opaqueQuadCount(), raw.translucentQuadCount(),
                yBounds, 0);

        if (existingIdx >= 0) {
            LodTileDesc old = sortedDescs[existingIdx];
            totalQuads -= old.totalQuadCount();
            releaseOldAllocations(existingIdx, releaseTimelineValue);
            sortedDescs[existingIdx] = desc;
            opaqueAllocSize[existingIdx] = opBytes;
            transAllocSize[existingIdx] = trBytes;
            darkOpaqueQuads[existingIdx] = darkQuads;
        } else {
            int insertPos = -(existingIdx + 1);
            ensureCapacity(count + 1);
            int tail = count - insertPos;
            if (tail > 0) {
                System.arraycopy(sortedKeys, insertPos, sortedKeys, insertPos + 1, tail);
                System.arraycopy(sortedDescs, insertPos, sortedDescs, insertPos + 1, tail);
                System.arraycopy(opaqueAllocSize, insertPos, opaqueAllocSize, insertPos + 1, tail);
                System.arraycopy(transAllocSize, insertPos, transAllocSize, insertPos + 1, tail);
                System.arraycopy(darkOpaqueQuads, insertPos, darkOpaqueQuads, insertPos + 1, tail);
            }
            sortedKeys[insertPos] = key;
            sortedDescs[insertPos] = desc;
            opaqueAllocSize[insertPos] = opBytes;
            transAllocSize[insertPos] = trBytes;
            darkOpaqueQuads[insertPos] = darkQuads;
            count++;
        }

        totalQuads += desc.totalQuadCount();
        uploadCount++;
        generation++;
        return true;
    }

    /** Updates the near-overlap mask of a resident tile without moving or re-uploading geometry. */
    public synchronized boolean updateNearOverlapMask(int lodLevel, int tileX, int tileZ, int mask16) {
        if (mask16 < 0 || mask16 > 0xFFFF) {
            // Checked before the residency lookup: an out-of-field mask used
            // to be silently dropped when the tile was not resident, while
            // the same mask on a resident tile threw from the descriptor.
            throw new IllegalArgumentException(
                    "nearOverlapMask16 out of 0..65535: " + mask16);
        }
        long key = LodTileGeometryRaw.tileKey(lodLevel, tileX, tileZ);
        int idx = Arrays.binarySearch(sortedKeys, 0, count, key);
        if (idx < 0) {
            return false;
        }
        LodTileDesc cur = sortedDescs[idx];
        if (cur.nearOverlapMask16() == mask16) {
            return false;
        }
        sortedDescs[idx] = cur.withNearOverlapMask16(mask16);
        generation++;
        return true;
    }

    public synchronized boolean removeTile(int lodLevel, int tileX, int tileZ, long releaseTimelineValue) {
        return removeTile(LodTileGeometryRaw.tileKey(lodLevel, tileX, tileZ), releaseTimelineValue);
    }

    public synchronized boolean removeTile(long key, long releaseTimelineValue) {
        int idx = Arrays.binarySearch(sortedKeys, 0, count, key);
        if (idx < 0) {
            return false;
        }
        totalQuads -= sortedDescs[idx].totalQuadCount();
        releaseOldAllocations(idx, releaseTimelineValue);
        int tail = count - idx - 1;
        if (tail > 0) {
            System.arraycopy(sortedKeys, idx + 1, sortedKeys, idx, tail);
            System.arraycopy(sortedDescs, idx + 1, sortedDescs, idx, tail);
            System.arraycopy(opaqueAllocSize, idx + 1, opaqueAllocSize, idx, tail);
            System.arraycopy(transAllocSize, idx + 1, transAllocSize, idx, tail);
            System.arraycopy(darkOpaqueQuads, idx + 1, darkOpaqueQuads, idx, tail);
        }
        count--;
        sortedDescs[count] = null;
        generation++;
        return true;
    }

    public synchronized void clear(long releaseTimelineValue) {
        for (int i = 0; i < count; i++) {
            releaseOldAllocations(i, releaseTimelineValue);
            sortedDescs[i] = null;
        }
        count = 0;
        totalQuads = 0L;
        generation++;
    }

    public synchronized void collectCompleted(long completedTimelineValue) {
        slabRegion.collectCompleted(completedTimelineValue);
    }

    /**
     * Writes all resident {@link LodTileDesc}s sequentially into {@code dst} (48 B stride) and,
     * when {@code outCopy} is non-null, mirrors them into it slot for slot. Both destinations
     * must hold every resident tile: the sizes are checked before anything is written, so a
     * refused snapshot leaves {@code dst} and {@code outCopy} untouched instead of publishing
     * a partial table whose returned count names slots that were never written.
     */
    public synchronized int snapshotDescriptors(MemorySegment dst, LodTileDesc[] outCopy) {
        if (dst == null) {
            throw new IllegalArgumentException(
                    "snapshotDescriptors dst must not be null (resident tiles=" + count + ")");
        }
        long neededBytes = (long) count * LodTileDesc.BYTE_SIZE;
        if (dst.byteSize() < neededBytes) {
            throw new IllegalArgumentException(
                    "snapshotDescriptors dst is " + dst.byteSize() + " bytes but " + count
                            + " resident tiles need " + neededBytes + " bytes");
        }
        if (outCopy != null && outCopy.length < count) {
            throw new IllegalArgumentException(
                    "snapshotDescriptors outCopy holds " + outCopy.length
                            + " descriptors but " + count + " tiles are resident");
        }
        for (int i = 0; i < count; i++) {
            LodTileDesc d = sortedDescs[i];
            d.writeTo(dst, (long) i * LodTileDesc.BYTE_SIZE);
            if (outCopy != null) {
                outCopy[i] = d;
            }
        }
        return count;
    }

    public synchronized int tileCount() {
        return count;
    }

    public synchronized long generation() {
        return generation;
    }

    public synchronized long usedBytes() {
        return slabRegion.usedBytes();
    }

    public synchronized long capacityBytes() {
        return slabRegion.capacity();
    }

    public synchronized long totalQuads() {
        return totalQuads;
    }

    public synchronized long uploadCount() {
        return uploadCount;
    }

    public synchronized long refusalCount() {
        return refusalCount;
    }

    /** Dark opaque quad count of the tile at sorted slot {@code slot} (0 when out of range). */
    public synchronized int darkOpaqueQuadsAt(int slot) {
        return slot >= 0 && slot < count ? darkOpaqueQuads[slot] : 0;
    }

    /** Sum of {@link #darkOpaqueQuadsAt} over all resident tiles. */
    public synchronized long totalDarkOpaqueQuads() {
        long total = 0L;
        for (int i = 0; i < count; i++) {
            total += darkOpaqueQuads[i];
        }
        return total;
    }

    /**
     * Counts opaque quads whose packed light is fully dark: word2 skyLight (bits 0-3)
     * and blockLight (bits 4-7) both zero — i.e. the low byte of word2 is zero — and
     * word1's emissive bit (bit 31, the bit the fragment stage bypasses the lightmap
     * for) clear. Runs at upload time only; never on the presentation path.
     */
    static int countDarkOpaqueQuads(int[] opaqueWords, int quadCount) {
        if (opaqueWords == null) {
            return 0;
        }
        int dark = 0;
        int words = Math.min(opaqueWords.length, quadCount * 3);
        for (int w = 0; w + 2 < words; w += 3) {
            int word1 = opaqueWords[w + 1];
            int word2 = opaqueWords[w + 2];
            if ((word2 & 0xFF) == 0 && word1 >= 0) {
                dark++;
            }
        }
        return dark;
    }

    private void releaseOldAllocations(int idx, long releaseTimelineValue) {
        LodTileDesc old = sortedDescs[idx];
        long opSz = opaqueAllocSize[idx];
        long trSz = transAllocSize[idx];
        if (opSz > 0L) {
            slabRegion.releaseDeferred(old.opaqueOffset(), opSz, releaseTimelineValue);
        }
        if (trSz > 0L) {
            slabRegion.releaseDeferred(old.translucentOffset(), trSz, releaseTimelineValue);
        }
    }

    private void ensureCapacity(int needed) {
        if (needed <= sortedKeys.length) return;
        int cap = Math.max(sortedKeys.length * 2, needed);
        sortedKeys = Arrays.copyOf(sortedKeys, cap);
        sortedDescs = Arrays.copyOf(sortedDescs, cap);
        opaqueAllocSize = Arrays.copyOf(opaqueAllocSize, cap);
        transAllocSize = Arrays.copyOf(transAllocSize, cap);
        darkOpaqueQuads = Arrays.copyOf(darkOpaqueQuads, cap);
    }

    private static void copyIntWords(MemorySegment dst, int[] words, int wordCount) {
        MemorySegment.copy(words, 0, dst, ValueLayout.JAVA_INT, 0L, wordCount);
    }
}
