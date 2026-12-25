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

    /**
     * Every budget must be positive (and the time budgets finite): a non-positive upload cap
     * drains nothing forever, a non-positive cache cap evicts every chunk on insert, and a
     * NaN time budget compares false against every measurement, so none of them can mean
     * "disabled" — they only fail silently far from the construction site. Refuse by name.
     * The factories below only ever build positive, finite values.
     */
    public LodBudgetLimits {
        if (gpuSlabBytes <= 0) {
            throw new IllegalArgumentException("gpuSlabBytes must be positive: " + gpuSlabBytes);
        }
        if (maxResidentTiles <= 0) {
            throw new IllegalArgumentException("maxResidentTiles must be positive: " + maxResidentTiles);
        }
        if (cpuColumnarCacheBytes <= 0) {
            throw new IllegalArgumentException(
                    "cpuColumnarCacheBytes must be positive: " + cpuColumnarCacheBytes);
        }
        if (maxUploadsPerFrame <= 0) {
            throw new IllegalArgumentException(
                    "maxUploadsPerFrame must be positive: " + maxUploadsPerFrame);
        }
        if (maxUploadBytesPerFrame <= 0) {
            throw new IllegalArgumentException(
                    "maxUploadBytesPerFrame must be positive: " + maxUploadBytesPerFrame);
        }
        if (maxMeshThreads <= 0) {
            throw new IllegalArgumentException("maxMeshThreads must be positive: " + maxMeshThreads);
        }
        if (!Double.isFinite(gpuTimeBudgetMs) || gpuTimeBudgetMs <= 0) {
            throw new IllegalArgumentException(
                    "gpuTimeBudgetMs must be positive and finite: " + gpuTimeBudgetMs);
        }
        if (!Double.isFinite(cpuMainThreadBudgetMs) || cpuMainThreadBudgetMs <= 0) {
            throw new IllegalArgumentException(
                    "cpuMainThreadBudgetMs must be positive and finite: " + cpuMainThreadBudgetMs);
        }
    }

    public static final long SLAB_UMA_RD32 = 32L * 1024L * 1024L;
    public static final long SLAB_UMA_CONSERVATIVE = 24L * 1024L * 1024L;
    public static final long SLAB_EXTENDED = 64L * 1024L * 1024L;

    public static final long CPU_CACHE_RD32 = 48L * 1024L * 1024L;
    public static final long CPU_CACHE_EXTENDED = 96L * 1024L * 1024L;

    /**
     * Absolute ceiling for the resident tile store and the descriptor arrays sized from it
     * (Lane4LodFrontend). Must cover {@link #ringResidencyDemand(int)} at the largest
     * configurable LOD distance (256 chunks → 1897 tiles), because the store is built once
     * and the distance can be raised afterwards without rebuilding it.
     */
    public static final int MAX_TILES_HARD_CAP = 2048;

    /**
     * Worst-case simultaneous residency of the clipmap rings, in tiles, for a configured LOD
     * distance: every active level's ring filled out to its eviction radius (ring radius + 1
     * hysteresis tile, §2.5), minus the inner-hole exclusion of levels ≥ 2. Mirrors the ring
     * geometry of {@code FacetLodDriver} (L1 tiles span 4×4 chunks, each coarser level doubles;
     * level distance caps are 32 / 64 / the configured distance).
     *
     * <p>The resident cap must be at least this demand: below it, a full ring structurally
     * refuses the tiles that complete it (at distance 128 demand is 1033 tiles, which both the
     * old per-distance tier of 768 and the old hard cap of 1024 fell short of), and a refused
     * upload used to be discarded with no retry, leaving a permanent hole in the ring.
     */
    public static int ringResidencyDemand(int lodDistanceChunks) {
        int dist = Math.max(16, Math.min(256, lodDistanceChunks));
        int maxLevel = dist <= 32 ? 1 : (dist <= 64 ? 2 : 3);
        int total = 0;
        int innerRadius = 0;
        for (int level = 1; level <= maxLevel; level++) {
            int chunksPerTile = 4 << (level - 1);
            int levelDist = level == 1 ? Math.min(32, dist)
                    : (level == 2 ? Math.min(64, dist) : dist);
            int radius = Math.max(2, (levelDist + chunksPerTile - 1) / chunksPerTile);
            int span = 2 * (radius + 1) + 1; // ring diameter including the hysteresis margin
            int tiles = span * span;
            if (level >= 2) {
                int exclude = Math.max(0, innerRadius / 2 - 1);
                if (exclude > 0) {
                    int hole = 2 * exclude - 1;
                    tiles -= hole * hole;
                }
            }
            total += tiles;
            innerRadius = radius;
        }
        return total;
    }

    public static LodBudgetLimits forDevice(boolean integratedGpu, int lodDistanceChunks, int availableCores) {
        int meshThreads = Math.min(2, Math.max(1, (availableCores - 2) / 2));
        boolean extended = lodDistanceChunks > 32;
        int maxTiles = ringResidencyDemand(lodDistanceChunks);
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

    /**
     * K-L4-2 / K-L4-3 fallback profile for low-RAM or CPU-constrained UMA systems. The tile
     * cap deliberately under-provisions against {@link #ringResidencyDemand(int)} (256 tiles):
     * on this profile a full ring can still refuse uploads, but refusals now retry and, on
     * exhaustion, drop with a log line instead of vanishing silently.
     */
    public static LodBudgetLimits umaConservative() {
        return new LodBudgetLimits(
                SLAB_UMA_CONSERVATIVE,
                256,
                CPU_CACHE_RD32,
                1,
                128L * 1024L,
                1,
                true,
                1.0,
                0.35);
    }
}
