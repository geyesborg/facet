package org.soutalab.facet.core.lod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A budget profile with a non-positive or non-finite field does not disable anything: the
 * upload drain loops on {@code uploaded < maxUploadsPerFrame} and would never drain, the
 * columnar cache evicts on every insert, and a NaN time budget compares false against every
 * measurement. Construction must refuse those values by name; the factories stay legal.
 */
class LodBudgetLimitsContractTest {

    private static LodBudgetLimits build(long slab, int tiles, long cache, int uploads,
                                         long uploadBytes, int threads,
                                         double gpuMs, double cpuMs) {
        return new LodBudgetLimits(slab, tiles, cache, uploads, uploadBytes, threads,
                true, gpuMs, cpuMs);
    }

    private static LodBudgetLimits legal() {
        return build(32L * 1024 * 1024, 361, 48L * 1024 * 1024, 2, 256L * 1024, 1, 1.0, 0.35);
    }

    @Test
    void legalProfileAndFactoriesConstructUnchanged() {
        LodBudgetLimits b = legal();
        assertEquals(361, b.maxResidentTiles());
        assertEquals(2, b.maxUploadsPerFrame());
        // Every factory profile, both device classes and the conservative fallback.
        for (boolean integrated : new boolean[] {true, false}) {
            for (int dist : new int[] {16, 32, 64, 128, 256}) {
                LodBudgetLimits f = LodBudgetLimits.forDevice(integrated, dist, 8);
                assertTrue(f.gpuSlabBytes() > 0 && f.maxResidentTiles() > 0
                        && f.cpuColumnarCacheBytes() > 0 && f.maxUploadsPerFrame() > 0
                        && f.maxUploadBytesPerFrame() > 0 && f.maxMeshThreads() > 0
                        && f.gpuTimeBudgetMs() > 0 && f.cpuMainThreadBudgetMs() > 0);
            }
        }
        assertEquals(256, LodBudgetLimits.umaConservative().maxResidentTiles());
    }

    @Test
    void nonPositiveByteAndCountBudgetsAreRefusedByName() {
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> build(0, 361, 48L << 20, 2, 256L << 10, 1, 1.0, 0.35))
                .getMessage().contains("gpuSlabBytes"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> build(32L << 20, 0, 48L << 20, 2, 256L << 10, 1, 1.0, 0.35))
                .getMessage().contains("maxResidentTiles"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> build(32L << 20, 361, -1, 2, 256L << 10, 1, 1.0, 0.35))
                .getMessage().contains("cpuColumnarCacheBytes"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> build(32L << 20, 361, 48L << 20, 0, 256L << 10, 1, 1.0, 0.35))
                .getMessage().contains("maxUploadsPerFrame"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> build(32L << 20, 361, 48L << 20, 2, 0, 1, 1.0, 0.35))
                .getMessage().contains("maxUploadBytesPerFrame"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> build(32L << 20, 361, 48L << 20, 2, 256L << 10, 0, 1.0, 0.35))
                .getMessage().contains("maxMeshThreads"));
    }

    @Test
    void nonPositiveOrNonFiniteTimeBudgetsAreRefusedByName() {
        for (double bad : new double[] {0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> build(32L << 20, 361, 48L << 20, 2, 256L << 10, 1, bad, 0.35))
                    .getMessage().contains("gpuTimeBudgetMs"), "gpuTimeBudgetMs=" + bad);
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> build(32L << 20, 361, 48L << 20, 2, 256L << 10, 1, 1.0, bad))
                    .getMessage().contains("cpuMainThreadBudgetMs"), "cpuMainThreadBudgetMs=" + bad);
        }
    }
}
