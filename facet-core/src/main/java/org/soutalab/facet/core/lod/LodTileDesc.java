package org.soutalab.facet.core.lod;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The 48-byte GPU descriptor of one resident Lane 4 LOD tile (DESIGN-LANE4 §2.3):
 * std430 16-byte aligned so CPU writes match the GLSL {@code LodTileDesc} array stride exactly.
 * <p>
 * Layout:
 * <ul>
 *   <li>offset 0..11: {@code ivec3 tileOriginBlocks} (x, y, z in world blocks)</li>
 *   <li>offset 12..15: {@code uint lodAndFlags} — {@code lodLevel(3b:0..2) | active(1b:3)
 *       | nearOverlapMask16(16b:4..19)}</li>
 *   <li>offset 16..23: {@code uint64_t opaqueOffset} (byte offset in LodSlabSpace)</li>
 *   <li>offset 24..31: {@code uint64_t translucentOffset} (byte offset in LodSlabSpace)</li>
 *   <li>offset 32..35: {@code uint opaqueQuadCount}</li>
 *   <li>offset 36..39: {@code uint translucentQuadCount}</li>
 *   <li>offset 40..43: {@code uint packedYBounds} ({@code minY(16b) | maxY(16b)})</li>
 *   <li>offset 44..47: {@code uint reserved}</li>
 * </ul>
 */
public record LodTileDesc(
        int tileOriginX,
        int tileOriginY,
        int tileOriginZ,
        int lodAndFlags,
        long opaqueOffset,
        long translucentOffset,
        int opaqueQuadCount,
        int translucentQuadCount,
        int packedYBounds,
        int reserved) {

    public static final long BYTE_SIZE = 48L;

    public static final int FLAG_ACTIVE = 1 << 3;
    public static final int LEVEL_MASK = 0x7;
    public static final int NEAR_OVERLAP_SHIFT = 4;
    public static final int NEAR_OVERLAP_MASK = 0xFFFF;

    public static final MemoryLayout LAYOUT = MemoryLayout.structLayout(
            ValueLayout.JAVA_INT.withName("tileOriginX"),
            ValueLayout.JAVA_INT.withName("tileOriginY"),
            ValueLayout.JAVA_INT.withName("tileOriginZ"),
            ValueLayout.JAVA_INT.withName("lodAndFlags"),
            ValueLayout.JAVA_LONG.withName("opaqueOffset"),
            ValueLayout.JAVA_LONG.withName("translucentOffset"),
            ValueLayout.JAVA_INT.withName("opaqueQuadCount"),
            ValueLayout.JAVA_INT.withName("translucentQuadCount"),
            ValueLayout.JAVA_INT.withName("packedYBounds"),
            ValueLayout.JAVA_INT.withName("reserved"));

    static {
        if (LAYOUT.byteSize() != BYTE_SIZE) {
            throw new ExceptionInInitializerError("LodTileDesc layout is " + LAYOUT.byteSize()
                    + " bytes, the contract says " + BYTE_SIZE);
        }
    }

    public LodTileDesc {
        int namedLodAndFlags = LEVEL_MASK | FLAG_ACTIVE
                | (NEAR_OVERLAP_MASK << NEAR_OVERLAP_SHIFT);
        if ((lodAndFlags & ~namedLodAndFlags) != 0) {
            throw new IllegalArgumentException(
                    "lodAndFlags has unnamed bits set: " + lodAndFlags);
        }
        if (reserved != 0) {
            throw new IllegalArgumentException("reserved must be zero: " + reserved);
        }
        if (opaqueOffset < 0L || translucentOffset < 0L) {
            throw new IllegalArgumentException("slab offsets must not be negative");
        }
        if (opaqueQuadCount < 0 || translucentQuadCount < 0) {
            throw new IllegalArgumentException("quad counts must not be negative");
        }
        int minY = packedYBounds & 0xFFFF;
        int maxY = (packedYBounds >>> 16) & 0xFFFF;
        if (minY > maxY) {
            throw new IllegalArgumentException(
                    "packedYBounds minY above maxY: " + minY + " > " + maxY);
        }
    }

    public static int packLodAndFlags(int lodLevel, boolean active, int nearOverlapMask16) {
        if (lodLevel < 0 || lodLevel > 7) {
            throw new IllegalArgumentException("lodLevel out of 0..7: " + lodLevel);
        }
        checkNearOverlapMask16(nearOverlapMask16);
        return (lodLevel & LEVEL_MASK)
                | (active ? FLAG_ACTIVE : 0)
                | (nearOverlapMask16 << NEAR_OVERLAP_SHIFT);
    }

    private static void checkNearOverlapMask16(int nearOverlapMask16) {
        if (nearOverlapMask16 < 0 || nearOverlapMask16 > NEAR_OVERLAP_MASK) {
            throw new IllegalArgumentException(
                    "nearOverlapMask16 out of 0..65535: " + nearOverlapMask16);
        }
    }

    public static int packYBounds(int minY, int maxY) {
        if (minY < 0 || minY > 0xFFFF || maxY < 0 || maxY > 0xFFFF) {
            throw new IllegalArgumentException(
                    "Y bounds out of 0..65535: " + minY + ".." + maxY);
        }
        if (minY > maxY) {
            throw new IllegalArgumentException(
                    "Y bounds minY above maxY: " + minY + " > " + maxY);
        }
        return minY | (maxY << 16);
    }

    public int lodLevel() {
        return lodAndFlags & LEVEL_MASK;
    }

    public boolean active() {
        return (lodAndFlags & FLAG_ACTIVE) != 0;
    }

    public int nearOverlapMask16() {
        return (lodAndFlags >>> NEAR_OVERLAP_SHIFT) & NEAR_OVERLAP_MASK;
    }

    /** Horizontal voxel size in blocks for this tile's LOD level (L1=2, L2=4, L3=8, L4=16). */
    public int voxelSizeBlocks() {
        return 1 << lodLevel();
    }

    /** Horizontal tile width in blocks (32 voxels * voxelSizeBlocks: L1=64, L2=128, L3=256, L4=512). */
    public int tileWidthBlocks() {
        return 32 << lodLevel();
    }

    public int minY() {
        return packedYBounds & 0xFFFF;
    }

    public int maxY() {
        return (packedYBounds >>> 16) & 0xFFFF;
    }

    /**
     * Total quads in both streams, widened before adding: each count is a
     * non-negative int, so their sum can pass {@link Integer#MAX_VALUE} and
     * an int total would wrap negative into the tile store's long census.
     */
    public long totalQuadCount() {
        return (long) opaqueQuadCount + translucentQuadCount;
    }

    public LodTileDesc withNearOverlapMask16(int mask16) {
        checkNearOverlapMask16(mask16);
        int updated = (lodAndFlags & ~(NEAR_OVERLAP_MASK << NEAR_OVERLAP_SHIFT))
                | (mask16 << NEAR_OVERLAP_SHIFT);
        return new LodTileDesc(tileOriginX, tileOriginY, tileOriginZ, updated,
                opaqueOffset, translucentOffset, opaqueQuadCount, translucentQuadCount,
                packedYBounds, reserved);
    }

    public void writeTo(MemorySegment segment, long offset) {
        segment.set(ValueLayout.JAVA_INT, offset, tileOriginX);
        segment.set(ValueLayout.JAVA_INT, offset + 4L, tileOriginY);
        segment.set(ValueLayout.JAVA_INT, offset + 8L, tileOriginZ);
        segment.set(ValueLayout.JAVA_INT, offset + 12L, lodAndFlags);
        segment.set(ValueLayout.JAVA_LONG, offset + 16L, opaqueOffset);
        segment.set(ValueLayout.JAVA_LONG, offset + 24L, translucentOffset);
        segment.set(ValueLayout.JAVA_INT, offset + 32L, opaqueQuadCount);
        segment.set(ValueLayout.JAVA_INT, offset + 36L, translucentQuadCount);
        segment.set(ValueLayout.JAVA_INT, offset + 40L, packedYBounds);
        segment.set(ValueLayout.JAVA_INT, offset + 44L, reserved);
    }

    public static LodTileDesc readFrom(MemorySegment segment, long offset) {
        return new LodTileDesc(
                segment.get(ValueLayout.JAVA_INT, offset),
                segment.get(ValueLayout.JAVA_INT, offset + 4L),
                segment.get(ValueLayout.JAVA_INT, offset + 8L),
                segment.get(ValueLayout.JAVA_INT, offset + 12L),
                segment.get(ValueLayout.JAVA_LONG, offset + 16L),
                segment.get(ValueLayout.JAVA_LONG, offset + 24L),
                segment.get(ValueLayout.JAVA_INT, offset + 32L),
                segment.get(ValueLayout.JAVA_INT, offset + 36L),
                segment.get(ValueLayout.JAVA_INT, offset + 40L),
                segment.get(ValueLayout.JAVA_INT, offset + 44L));
    }
}
