package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins the one-probe {@code logicalSizeOf} (#1822 seat 58): the recorded-size map answers absent
 * names with a -1 sentinel, which is safe only because every recorded size is 0 or positive.
 * A recorded zero must still beat the capacity fallback (#387), an absent name must still fall
 * back to whatever capacity the caller passes, and no refused size may become a recorded one.
 * Names are large and arbitrary so no {@code NativeGeometryBuffer} registration can answer.
 */
class BufferStorageRecordLogicalSizeContractTest {

    private static final int NAME = 100_002;
    private static final int OTHER = 100_003;

    private static BufferStorageRecord record() {
        return new BufferStorageRecord(
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<ByteBuffer>());
    }

    @Test
    void anAbsentNameFallsBackToTheCallersCapacityExactly() {
        BufferStorageRecord record = record();
        assertEquals(123, record.logicalSizeOf(NAME, 123));
        assertEquals(0, record.logicalSizeOf(NAME, 0));
        assertEquals(-7, record.logicalSizeOf(NAME, -7));
        assertEquals(Integer.MAX_VALUE, record.logicalSizeOf(OTHER, Integer.MAX_VALUE));
    }

    @Test
    void aRecordedZeroIsASizeNotAnAbsence() {
        BufferStorageRecord record = record();
        record.bufferDataFor(NAME, 32, 0L);
        assertEquals(32, record.logicalSizeOf(NAME, 999));
        record.bufferDataFor(NAME, 0, 0L);
        assertEquals(0, record.logicalSizeOf(NAME, 77));
        // Recording again after the zero answers the new size, not the sentinel or the fallback.
        record.bufferDataFor(NAME, 5, 0L);
        assertEquals(5, record.logicalSizeOf(NAME, 77));
    }

    @Test
    void shrinkAndForgetKeepTheSameAnswers() {
        BufferStorageRecord record = record();
        record.bufferDataFor(NAME, 64, 0L);
        record.bufferDataFor(NAME, 16, 0L);
        assertEquals(16, record.logicalSizeOf(NAME, 64));
        record.forget(NAME);
        assertEquals(64, record.logicalSizeOf(NAME, 64));
        record.forget(NAME);
        assertEquals(64, record.logicalSizeOf(NAME, 64));
    }

    @Test
    void refusedSizesNeverBecomeRecordedSizes() {
        BufferStorageRecord record = record();
        record.bufferDataFor(NAME, -1, 0L);
        record.bufferDataFor(NAME, (long) Integer.MAX_VALUE + 1L, 0L);
        record.bufferDataFor(0, 16, 0L);
        assertEquals(55, record.logicalSizeOf(NAME, 55));
        // A refused redefinition also leaves an existing recorded size untouched.
        record.bufferDataFor(NAME, 24, 0L);
        record.bufferDataFor(NAME, -24, 0L);
        assertEquals(24, record.logicalSizeOf(NAME, 55));
    }

    @Test
    void namesAnswerIndependently() {
        BufferStorageRecord record = record();
        record.bufferDataFor(NAME, 10, 0L);
        record.bufferDataFor(OTHER, 0, 0L);
        assertEquals(10, record.logicalSizeOf(NAME, 99));
        assertEquals(0, record.logicalSizeOf(OTHER, 99));
        // OTHER is NAME + 1, so the absent name must step past both.
        assertEquals(99, record.logicalSizeOf(OTHER + 1, 99));
    }
}
