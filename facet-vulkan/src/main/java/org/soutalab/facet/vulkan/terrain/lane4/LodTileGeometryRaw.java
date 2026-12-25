package org.soutalab.facet.vulkan.terrain.lane4;

/**
 * Zero-object-per-quad upload payload for one Lane 4 32×32 LOD tile, mirroring Lane 1's
 * {@code SectionGeometryRaw}. Each quad occupies 3 {@code int}s (12 bytes: word0, word1, word2).
 */
public record LodTileGeometryRaw(
        int lodLevel,
        int tileX,
        int tileZ,
        int tileOriginX,
        int tileOriginY,
        int tileOriginZ,
        int nearOverlapMask16,
        int[] opaqueWords,
        int opaqueQuadCount,
        int[] translucentWords,
        int translucentQuadCount,
        int minY,
        int maxY) {

    // The key is the tile's identity in every resident/queued/dirty table:
    // 3 bits of level over two signed 28-bit tile coordinates (the driver
    // sign-extends exactly those 28 bits back out). Masking a value the
    // fields cannot hold would silently alias it onto a different tile's
    // key, so one tile could replace, evict or mark dirty another. Refuse
    // it where the key is minted instead. The 28-bit tile range is
    // +-134M tiles - +-8.6B blocks at L1, past int block coordinates -
    // and production levels are 1..3 inside the documented 0..7.
    private static final int MIN_TILE_COORD = -(1 << 27);
    private static final int MAX_TILE_COORD = (1 << 27) - 1;

    public LodTileGeometryRaw {
        requireKeyable(lodLevel, tileX, tileZ);
    }

    private static void requireKeyable(int lodLevel, int tileX, int tileZ) {
        if (lodLevel < 0 || lodLevel > 7) {
            throw new IllegalArgumentException(
                    "lodLevel must be in 0..7 for a tile key, got " + lodLevel);
        }
        if (tileX < MIN_TILE_COORD || tileX > MAX_TILE_COORD) {
            throw new IllegalArgumentException(
                    "tileX must be a signed 28-bit tile coordinate, got " + tileX);
        }
        if (tileZ < MIN_TILE_COORD || tileZ > MAX_TILE_COORD) {
            throw new IllegalArgumentException(
                    "tileZ must be a signed 28-bit tile coordinate, got " + tileZ);
        }
    }

    public static long tileKey(int lodLevel, int tileX, int tileZ) {
        requireKeyable(lodLevel, tileX, tileZ);
        return (((long) (lodLevel & 0x7)) << 56)
                | (((long) (tileX & 0xFFFFFFF)) << 28)
                | ((long) (tileZ & 0xFFFFFFF));
    }

    public long key() {
        return tileKey(lodLevel, tileX, tileZ);
    }

    public boolean isEmpty() {
        return opaqueQuadCount == 0 && translucentQuadCount == 0;
    }

    public long totalBytes() {
        return (long) (opaqueQuadCount + translucentQuadCount) * 12L;
    }
}
