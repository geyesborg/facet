package org.soutalab.facet.core.lod;

/**
 * Hard memory, upload, thread, and frame-time budgets for Lane 4 (DESIGN-LANE4 §4.2, D-L4-6,
 * K-L4-2, K-L4-3). Budgets are selected by device class (integrated UMA vs discrete GPU) and
 * configured LOD render distance.
 */
public record LodBudgetLimits(
        long gpuSlabBytes,
        int maxResidentTiles,
        long cpuColumnarCacheBytes,
        int maxUploadsPerFrame,
        long maxUploadBytesPerFrame,
        int maxMeshThreads,
        boolean cpuFrustumCullDefault,
        double gpuTimeBudgetMs,
        double cpuMainThreadBudgetMs) {

    public static final long SLAB_UMA_RD32 = 32L * 1024L * 1024L;
    public static final long SLAB_UMA_CONSERVATIVE = 24L * 1024L * 1024L;
    public static final long SLAB_EXTENDED = 64L * 1024L * 1024L;

    public static final long CPU_CACHE_RD32 = 48L * 1024L * 1024L;
    public static final long CPU_CACHE_EXTENDED = 96L * 1024L * 1024L;

    public static final int MAX_TILES_RD32 = 256;
    public static final int MAX_TILES_RD64 = 512;
    public static final int MAX_TILES_RD128 = 768;
    public static final int MAX_TILES_HARD_CAP = 1024;

    public static LodBudgetLimits forDevice(boolean integratedGpu, int lodDistanceChunks, int availableCores) {
        int meshThreads = Math.min(2, Math.max(1, (availableCores - 2) / 2));
        boolean extended = lodDistanceChunks > 32;
        int maxTiles = lodDistanceChunks <= 32 ? MAX_TILES_RD32
                : (lodDistanceChunks <= 64 ? MAX_TILES_RD64 : MAX_TILES_RD128);
        long cpuCache = extended ? CPU_CACHE_EXTENDED : CPU_CACHE_RD32;

        if (integratedGpu) {
            return new LodBudgetLimits(
                    extended ? SLAB_EXTENDED : SLAB_UMA_RD32,
                    maxTiles,
                    cpuCache,
                    2,
                    256L * 1024L,
                    meshThreads,
                    true,
                    extended ? 1.5 : 1.0,
                    extended ? 0.45 : 0.35);
        }
        return new LodBudgetLimits(
                SLAB_EXTENDED,
                maxTiles,
                CPU_CACHE_EXTENDED,
                8,
                1024L * 1024L,
                meshThreads,
                true,
                extended ? 1.5 : 1.0,
                extended ? 0.45 : 0.35);
    }

    /** K-L4-2 / K-L4-3 fallback profile for low-RAM or CPU-constrained UMA systems. */
    public static LodBudgetLimits umaConservative() {
        return new LodBudgetLimits(
                SLAB_UMA_CONSERVATIVE,
                MAX_TILES_RD32,
                CPU_CACHE_RD32,
                1,
                128L * 1024L,
                1,
                true,
                1.0,
                0.35);
    }
}
