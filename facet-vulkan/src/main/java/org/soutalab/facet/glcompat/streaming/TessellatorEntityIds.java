package org.soutalab.facet.glcompat.streaming;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.ITessellatorData;

import java.util.Arrays;

import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutLong;

/**
 * Entity, block entity and item ids of the vertices in the main Tessellator batch.
 *
 * <p>Ids only change at entity boundaries, so the batch is stored as runs: a start vertex plus the packed
 * ids that apply from there on. Runs are merged when a new id equals the previous one, which keeps the
 * expanded per-vertex array cheap to write at draw time. Run starts stay strictly increasing within the
 * live runs: a change reported after the vertex count rewound drops the runs past the rewind point, and
 * a change whose {@code previous} is not the ids this ledger last recorded describes a batch the ledger
 * never saw (a missed reset), so the ledger restarts from that change instead of appending to the stale
 * batch's runs.</p>
 */
public final class TessellatorEntityIds {

    private static Object owner;
    private static int runCount;
    private static int[] runStarts = new int[8];
    private static long[] runIds = new long[8];

    private TessellatorEntityIds() {}

    /**
     * Records that the packed ids changed while {@code previous} covered the vertices
     * before this point. The tessellator is passed explicitly: facet has no global
     * tessellator singleton for this layer to consult, so the owner of the batch being
     * accumulated (the pack executor) names it.
     */
    public static void onIdsChanged(ITessellatorData data, long previous, long next) {
        if (!data.isDrawing() || data.getVertexCount() == 0) return;
        final int start = data.getVertexCount();
        if (start < 0) {
            // A negative vertex count would record a run starting before the batch,
            // and write() would then store ids ahead of the destination buffer.
            throw new IllegalArgumentException("vertex count must not be negative, got " + start);
        }
        if (previous == next) return;
        final Object key = data;
        if (owner != key) {
            owner = key;
            runCount = 0;
        }
        // The vertex count rewound (a trimmed or restarted batch): runs starting past
        // this point describe vertices that no longer exist, so drop them before the
        // new run is appended or the starts stop increasing.
        while (runCount > 0 && runStarts[runCount - 1] > start) runCount--;
        if (runCount > 0 && runIds[runCount - 1] != previous) {
            // The ids in effect are not the ones last recorded, so these runs belong
            // to an earlier batch whose reset never arrived; restart the ledger from
            // this change rather than attributing its first vertices to that batch.
            runCount = 0;
        }
        if (runCount == 0) addRun(0, previous);
        if (runStarts[runCount - 1] == start) {
            runIds[runCount - 1] = next;
            if (runCount > 1 && runIds[runCount - 2] == next) runCount--;
        } else {
            addRun(start, next);
        }
    }

    /** Drops the tracked runs when the tessellator resets. */
    public static void onReset(Object tessellator) {
        if (tessellator != owner) return;
        owner = null;
        runCount = 0;
    }

    /** @return whether the given tessellator's queued vertices span more than one set of ids */
    public static boolean hasIdChanges(ITessellatorData tessellator) {
        return tessellator == owner && runCount > 1;
    }

    /** @return how many id runs cover the first {@code vertexCount} vertices of the given tessellator or buffer */
    public static int runsFor(Object tessellator, int vertexCount) {
        if (tessellator != owner || vertexCount <= 0) return 0;
        int runs = runCount;
        while (runs > 0 && runStarts[runs - 1] >= vertexCount) runs--;
        return runs;
    }

    /** The first run's ids, or 0 while no run is recorded (never a previous batch's stale slot). */
    static long firstRunIds() {
        return runCount == 0 ? 0L : runIds[0];
    }

    /**
     * Writes the packed ids of the first {@code vertexCount} vertices into {@code dst}, using
     * {@code stride} bytes per vertex. Only the first {@code runs} live runs are read, and no
     * vertex at or past {@code vertexCount} is written, however many runs are passed.
     */
    public static void write(long dst, int stride, int vertexCount, int runs) {
        if (runs < 0 || runs > runCount) {
            // Past the live runs the arrays hold a previous batch's stale starts and
            // ids, which would be written over this batch's vertices.
            throw new IllegalArgumentException(
                    "runs must be within the " + runCount + " recorded runs, got " + runs);
        }
        if (vertexCount < 0) {
            throw new IllegalArgumentException("vertex count must not be negative, got " + vertexCount);
        }
        if (runs == 0 || vertexCount == 0) return;
        if (dst == 0L) {
            throw new IllegalArgumentException("destination address must not be null");
        }
        if (stride < Long.BYTES) {
            // The ids are one long per vertex; a shorter stride stores each vertex's
            // ids over its neighbour's, and a non-positive one walks before dst.
            throw new IllegalArgumentException("stride must hold one long, got " + stride);
        }
        for (int run = 0; run < runs; run++) {
            final int runStart = runStarts[run];
            if (runStart >= vertexCount) continue;
            final int end = Math.min(run + 1 < runs ? runStarts[run + 1] : vertexCount, vertexCount);
            final long ids = runIds[run];
            for (int vertex = runStart; vertex < end; vertex++) {
                memPutLong(dst + (long) vertex * stride, ids);
            }
        }
    }

    private static void addRun(int start, long ids) {
        if (runCount == runStarts.length) {
            runStarts = Arrays.copyOf(runStarts, runCount * 2);
            runIds = Arrays.copyOf(runIds, runCount * 2);
        }
        runStarts[runCount] = start;
        runIds[runCount] = ids;
        runCount++;
    }
}
