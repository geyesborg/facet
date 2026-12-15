package org.soutalab.facet.vulkan.terrain.lane1;

/**
 * #1748 S1 census: cumulative clusters-tested / clusters-culled totals drained
 * from the main cull shader's counters 13/14 (see {@link Lane1Shaders}).
 *
 * <p>"Tested" is a valid-bounds 64-quad cluster the per-cluster frustum/Hi-Z
 * test was applied to; "culled" is one judged invisible by that test. The
 * culled/tested ratio is the yield the pre-registered S1 yield-gate threshold
 * (issue #1748) is set from: in a low-occlusion scene the ratio collapses
 * toward zero while the per-cluster test cost stays fixed, which is the S1
 * seat for the Vanilla Static p95 regression.
 *
 * <p>Samples arrive only while the {@code facet.debug.clusterCullCensus}
 * probe is on (the probe also keeps the cull counter buffers host-mapped so
 * the drain is a plain read at frame-slot reuse, the same seat the GPU
 * visibility drain uses). The {@code FACET_CLUSTER_CENSUS} line prints every
 * 60 drained dispatches and at {@link #flush()} so a leg log carries the
 * totals with their sample count.
 */
public final class ClusterCullCensus {

    private static long dispatches;
    private static long clustersTested;
    private static long clustersCulled;
    private static long sincePrint;

    private ClusterCullCensus() {
    }

    /** Records one drained cull dispatch's cluster counters. */
    public static synchronized void note(long tested, long culled) {
        dispatches++;
        clustersTested += tested;
        clustersCulled += culled;
        if (++sincePrint >= 60) {
            sincePrint = 0;
            printLine();
        }
    }

    /** Prints the cumulative line unconditionally (leg end / shutdown seat). */
    public static synchronized void flush() {
        if (dispatches > 0) {
            printLine();
        }
    }

    private static void printLine() {
        long yieldPermille = clustersTested > 0
                ? clustersCulled * 1000L / clustersTested : 0L;
        System.out.println("[Facet] FACET_CLUSTER_CENSUS dispatches=" + dispatches
                + " clustersTested=" + clustersTested
                + " clustersCulled=" + clustersCulled
                + " yieldPermille=" + yieldPermille);
    }
}
