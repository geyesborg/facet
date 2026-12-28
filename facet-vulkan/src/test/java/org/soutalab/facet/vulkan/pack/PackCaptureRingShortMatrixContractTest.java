package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract for a short or null capture matrix: the ring copies 16 elements of
 * each matrix, so anything shorter is refused before the byte store, the
 * metadata arrays, the entry count or (on the session route) the ledger id
 * move. Before this guard the array copy threw only after the bytes and half
 * the metadata were already written, leaving orphan bytes no entry owned and,
 * through the session, a ledger id with no ring entry behind it.
 */
class PackCaptureRingShortMatrixContractTest {

    private static final int FORMAT_ID = 1;
    private static final int DRAW_MODE = 7;

    private static float[] matrix(float seed, int length) {
        float[] matrix = new float[length];
        for (int i = 0; i < length; i++) {
            matrix[i] = seed + i;
        }
        return matrix;
    }

    private static int append(PackCaptureRing ring, long sourceAddress, int byteLength,
                              float[] modelView, float[] projection) {
        return ring.appendEntry(sourceAddress, byteLength, FORMAT_ID, DRAW_MODE,
                modelView, projection, 0L, 0L, 0, -1, null, false, -1);
    }

    private static MemorySegment source(Arena arena, byte[] bytes) {
        MemorySegment source = arena.allocate(bytes.length);
        source.copyFrom(MemorySegment.ofArray(bytes));
        return source;
    }

    @Test
    void refusedAppendMovesNoRingStateAndTheNextEntryTakesItsPlace() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                byte[] bytes = {3, 1, 4, 1, 5, 9};
                MemorySegment src = source(arena, bytes);
                // Every short shape, on each matrix in turn: null, empty, one
                // element and one short of the 16 copied.
                float[][] shortShapes = {null, new float[0], matrix(0.0f, 1), matrix(0.0f, 15)};
                for (float[] shortMatrix : shortShapes) {
                    assertThrows(IllegalArgumentException.class,
                            () -> append(ring, src.address(), bytes.length,
                                    shortMatrix, matrix(200.0f, 16)));
                    assertThrows(IllegalArgumentException.class,
                            () -> append(ring, src.address(), bytes.length,
                                    matrix(100.0f, 16), shortMatrix));
                    assertEquals(0, ring.entryCount(), "a refused append records no entry");
                    assertEquals(0, ring.byteSize(), "a refused append copies no bytes");
                }
                // The next valid entry lands exactly where the first refused one
                // would have: index 0, offset 0, its own bytes and matrices.
                assertEquals(0, append(ring, src.address(), bytes.length,
                        matrix(100.0f, 16), matrix(200.0f, 16)));
                assertEquals(1, ring.entryCount());
                assertEquals(bytes.length, ring.byteSize());
                assertArrayEquals(bytes, ring.copyEntryBytes(0));
                assertArrayEquals(matrix(100.0f, 16), ring.copyEntryModelView(0));
                assertArrayEquals(matrix(200.0f, 16), ring.copyEntryProjection(0));
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void longerMatricesStayValidAndOnlyTheFirstSixteenElementsAreCopied() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                byte[] bytes = {2, 7};
                MemorySegment src = source(arena, bytes);
                assertEquals(0, append(ring, src.address(), bytes.length,
                        matrix(100.0f, 17), matrix(200.0f, 32)));
                assertArrayEquals(matrix(100.0f, 16), ring.copyEntryModelView(0));
                assertArrayEquals(matrix(200.0f, 16), ring.copyEntryProjection(0));
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void refusedSessionCaptureBurnsNoLedgerId() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            Lane2CaptureSession session = new Lane2CaptureSession(7L);
            session.armExclusive(ring);
            try {
                byte[] bytes = {8, 6, 7, 5};
                MemorySegment src = source(arena, bytes);
                assertThrows(IllegalArgumentException.class, () -> session.captureExclusive(
                        Lane2CaptureLedger.InputKind.ENTITY, false, false,
                        0, false, Lane2CaptureLedger.SkySubStage.NONE,
                        src.address(), bytes.length, FORMAT_ID, DRAW_MODE,
                        matrix(100.0f, 16), matrix(200.0f, 15),
                        0L, 0L, 0, -1, null, false, -1));
                assertEquals(0, session.ledger().inputs().size(),
                        "the refused capture registers no ledger input");
                assertEquals(0, ring.entryCount());
                assertEquals(0, ring.byteSize());
                // The first accepted capture still takes id 1 and ring index 0,
                // so ids and entries stay aligned.
                long id = session.captureExclusive(
                        Lane2CaptureLedger.InputKind.ENTITY, false, false,
                        0, false, Lane2CaptureLedger.SkySubStage.NONE,
                        src.address(), bytes.length, FORMAT_ID, DRAW_MODE,
                        matrix(100.0f, 16), matrix(200.0f, 16),
                        0L, 0L, 0, -1, null, false, -1);
                assertEquals(1L, id);
                assertEquals(1, ring.entryCount());
                assertArrayEquals(bytes, session.payload(id).vertices());
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void lateCaptureAfterSealStillReturnsMinusOneWhateverTheMatrixShape() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            Lane2CaptureSession session = new Lane2CaptureSession(8L);
            session.armExclusive(ring);
            try {
                byte[] bytes = {1};
                MemorySegment src = source(arena, bytes);
                session.seal();
                long id = session.captureExclusive(
                        Lane2CaptureLedger.InputKind.ENTITY, false, false,
                        0, false, Lane2CaptureLedger.SkySubStage.NONE,
                        src.address(), bytes.length, FORMAT_ID, DRAW_MODE,
                        null, matrix(200.0f, 15),
                        0L, 0L, 0, -1, null, false, -1);
                assertEquals(-1L, id, "a late capture is counted, not refused by shape");
                assertEquals(1L, session.ledger().counters().captureAfterSeal());
                assertEquals(0, ring.entryCount());
                assertEquals(0, ring.byteSize());
            } finally {
                ring.close();
            }
        }
    }
}
