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

    public static long tileKey(int lodLevel, int tileX, int tileZ) {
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
