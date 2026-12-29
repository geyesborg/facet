package org.soutalab.facet.glcompat.streaming;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.ITessellatorData;
import org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The entity-id runs are a ledger over one batch: starts must stay increasing and
 * describe the batch being drawn, {@code write} must stay inside the vertices it was
 * given and the live runs, and a reset must not leave the previous batch's ids
 * readable. A rewound vertex count or a missed reset must not append the new
 * batch's runs to the stale ones.
 */
class TessellatorEntityIdsContractTest {

    private static final long A = 0xA1L;
    private static final long B = 0xB2L;
    private static final long C = 0xC3L;
    private static final long D = 0xD4L;
    private static final long SENTINEL = 0x5E17_1E1L;

    /** The smallest tessellator the ledger reads: drawing flag plus vertex count. */
    private static final class FakeTessellator implements ITessellatorData {
        boolean drawing = true;
        int vertexCount;

        @Override public boolean isDrawing() { return drawing; }
        @Override public void setDrawing(boolean drawing) { this.drawing = drawing; }
        @Override public int getVertexCount() { return vertexCount; }
        @Override public int[] getRawBuffer() { return new int[0]; }
        @Override public int getRawBufferIndex() { return 0; }
        @Override public int getRawBufferSize() { return 0; }
        @Override public void setRawBufferSize(int size) { }
        @Override public void setRawBuffer(int[] buffer) { }
        @Override public int getDrawMode() { return 0; }
        @Override public boolean hasTexture() { return false; }
        @Override public boolean hasColor() { return false; }
        @Override public boolean hasNormals() { return false; }
        @Override public boolean hasBrightness() { return false; }
        @Override public void angelica$reset() { }
    }

    private static void changeAt(FakeTessellator tess, int vertexCount, long previous, long next) {
        tess.vertexCount = vertexCount;
        TessellatorEntityIds.onIdsChanged(tess, previous, next);
    }

    private static long[] writeIds(int vertexCount, int runs, int slots) {
        long dst = MemoryUtilities.nmemAlloc((long) slots * Long.BYTES);
        assertNotEquals(MemoryUtilities.NULL, dst);
        try {
            for (int slot = 0; slot < slots; slot++) {
                MemoryUtilities.memPutLong(dst + (long) slot * Long.BYTES, SENTINEL);
            }
            TessellatorEntityIds.write(dst, Long.BYTES, vertexCount, runs);
            long[] ids = new long[slots];
            for (int slot = 0; slot < slots; slot++) {
                ids[slot] = MemoryUtilities.memGetLong(dst + (long) slot * Long.BYTES);
            }
            return ids;
        } finally {
            MemoryUtilities.nmemFree(dst);
        }
    }

    @Test
    void aRewoundVertexCountDropsTheRunsPastTheRewind() {
        FakeTessellator tess = new FakeTessellator();
        try {
            changeAt(tess, 10, A, B);
            changeAt(tess, 20, B, C);
            assertEquals(3, TessellatorEntityIds.runsFor(tess, 25));

            // The batch rewound to 15 vertices, where B was in effect, and the ids
            // change to D there: the run starting at 20 describes vertices that no
            // longer exist and must not survive behind the new run.
            changeAt(tess, 15, B, D);
            assertEquals(3, TessellatorEntityIds.runsFor(tess, 25));
            assertEquals(A, TessellatorEntityIds.firstRunIds());

            long[] ids = writeIds(18, 3, 20);
            for (int vertex = 0; vertex < 10; vertex++) assertEquals(A, ids[vertex]);
            for (int vertex = 10; vertex < 15; vertex++) assertEquals(B, ids[vertex]);
            for (int vertex = 15; vertex < 18; vertex++) assertEquals(D, ids[vertex]);
            assertEquals(SENTINEL, ids[18]);
            assertEquals(SENTINEL, ids[19]);
        } finally {
            TessellatorEntityIds.onReset(tess);
        }
    }

    @Test
    void aMissedResetRestartsTheLedgerInsteadOfAppendingToTheStaleBatch() {
        FakeTessellator tess = new FakeTessellator();
        try {
            changeAt(tess, 10, A, B);
            assertEquals(A, TessellatorEntityIds.firstRunIds());

            // No onReset arrived, but the next batch's first change reports ids the
            // ledger never recorded, so its first vertices are C's, not A's.
            changeAt(tess, 4, C, D);
            assertEquals(C, TessellatorEntityIds.firstRunIds());
            assertEquals(2, TessellatorEntityIds.runsFor(tess, 10));

            long[] ids = writeIds(6, 2, 6);
            for (int vertex = 0; vertex < 4; vertex++) assertEquals(C, ids[vertex]);
            for (int vertex = 4; vertex < 6; vertex++) assertEquals(D, ids[vertex]);
        } finally {
            TessellatorEntityIds.onReset(tess);
        }
    }

    @Test
    void writeStaysInsideTheVerticesAndTheLiveRuns() {
        FakeTessellator tess = new FakeTessellator();
        try {
            changeAt(tess, 10, A, B);

            // Both runs passed for an 8-vertex draw: the first run must stop at 8,
            // not run on to the second run's start at 10.
            long[] ids = writeIds(8, 2, 12);
            for (int vertex = 0; vertex < 8; vertex++) assertEquals(A, ids[vertex]);
            for (int vertex = 8; vertex < 12; vertex++) assertEquals(SENTINEL, ids[vertex]);

            // Shapes that cannot be honoured are refused before anything is stored:
            // runs past the live ones would read a previous batch's stale slots, and
            // a stride under one long would store each vertex over its neighbour.
            long dst = MemoryUtilities.nmemAlloc(4L * Long.BYTES);
            assertNotEquals(MemoryUtilities.NULL, dst);
            try {
                for (int slot = 0; slot < 4; slot++) {
                    MemoryUtilities.memPutLong(dst + (long) slot * Long.BYTES, SENTINEL);
                }
                assertThrows(IllegalArgumentException.class,
                        () -> TessellatorEntityIds.write(dst, Long.BYTES, 4, 3));
                assertThrows(IllegalArgumentException.class,
                        () -> TessellatorEntityIds.write(dst, Long.BYTES, 4, -1));
                assertThrows(IllegalArgumentException.class,
                        () -> TessellatorEntityIds.write(dst, Long.BYTES, -1, 2));
                assertThrows(IllegalArgumentException.class,
                        () -> TessellatorEntityIds.write(dst, 0, 4, 2));
                assertThrows(IllegalArgumentException.class,
                        () -> TessellatorEntityIds.write(dst, Long.BYTES - 1, 4, 2));
                assertThrows(IllegalArgumentException.class,
                        () -> TessellatorEntityIds.write(dst, -Long.BYTES, 4, 2));
                for (int slot = 0; slot < 4; slot++) {
                    assertEquals(SENTINEL, MemoryUtilities.memGetLong(dst + (long) slot * Long.BYTES));
                }
            } finally {
                MemoryUtilities.nmemFree(dst);
            }

            // A negative vertex count records no run starting before the batch.
            tess.vertexCount = -3;
            assertThrows(IllegalArgumentException.class,
                    () -> TessellatorEntityIds.onIdsChanged(tess, B, C));
            assertEquals(2, TessellatorEntityIds.runsFor(tess, 25));
            assertEquals(A, TessellatorEntityIds.firstRunIds());
        } finally {
            TessellatorEntityIds.onReset(tess);
        }
    }

    @Test
    void boundariesStayValidAndResetLeavesNothingReadable() {
        FakeTessellator tess = new FakeTessellator();
        FakeTessellator other = new FakeTessellator();
        try {
            // No change, no runs: reporting the ids already in effect splits nothing.
            changeAt(tess, 10, A, A);
            assertFalse(TessellatorEntityIds.hasIdChanges(tess));
            assertEquals(0, TessellatorEntityIds.runsFor(tess, 25));
            assertEquals(0L, TessellatorEntityIds.firstRunIds());

            // Opaque packed ids, extremes included, and a change at the same count
            // twice merging back into one run.
            changeAt(tess, 12, Long.MIN_VALUE, Long.MAX_VALUE);
            assertTrue(TessellatorEntityIds.hasIdChanges(tess));
            assertEquals(1, TessellatorEntityIds.runsFor(tess, 12));
            assertEquals(2, TessellatorEntityIds.runsFor(tess, 13));
            changeAt(tess, 12, Long.MAX_VALUE, Long.MIN_VALUE);
            assertFalse(TessellatorEntityIds.hasIdChanges(tess));
            assertEquals(Long.MIN_VALUE, TessellatorEntityIds.firstRunIds());

            // Not drawing and an empty batch record nothing; another tessellator
            // taking over starts its own ledger.
            tess.drawing = false;
            changeAt(tess, 30, Long.MIN_VALUE, B);
            tess.drawing = true;
            changeAt(tess, 0, Long.MIN_VALUE, B);
            assertEquals(1, TessellatorEntityIds.runsFor(tess, 40));
            changeAt(other, 5, C, D);
            assertEquals(0, TessellatorEntityIds.runsFor(tess, 40));
            assertEquals(C, TessellatorEntityIds.firstRunIds());

            // After reset the stale slots are unreachable, and empty writes no-op.
            TessellatorEntityIds.onReset(other);
            assertEquals(0L, TessellatorEntityIds.firstRunIds());
            assertEquals(0, TessellatorEntityIds.runsFor(other, 40));
            long[] ids = writeIds(0, 0, 2);
            assertEquals(SENTINEL, ids[0]);
            assertEquals(SENTINEL, ids[1]);
        } finally {
            TessellatorEntityIds.onReset(tess);
            TessellatorEntityIds.onReset(other);
        }
    }
}
