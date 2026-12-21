package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the #449 split owner: the named buffer-parameter answers live
 * in {@code DirectGlCaptureBufferQuery}. The guard seats answer 0 without any
 * recorded buffer state: an unregistered name has no native buffer and no
 * recorded storage, a non-GL_BUFFER_SIZE pname is always 0, and the entry's
 * delegating wrapper agrees with the owner on those seats.
 */
final class DirectGlCaptureBufferQueryTest {

    private static final int GL_BUFFER_SIZE = 0x8764;
    private static final int GL_BUFFER_USAGE = 0x8765;

    @Test
    void unregisteredNameAnswersZeroForBufferSizeInBothSpellings() {
        ByteBuffer out = MemoryUtil.memAlloc(8);
        try {
            long addr = MemoryUtil.memAddress(out);
            DirectGlCaptureBufferQuery.getNamedBufferParameter(
                    0, GL_BUFFER_SIZE, addr, false);
            assertEquals(0, MemoryUtil.memGetInt(addr));
            DirectGlCaptureBufferQuery.getNamedBufferParameter(
                    0, GL_BUFFER_SIZE, addr, true);
            assertEquals(0L, MemoryUtil.memGetLong(addr));
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void nonSizePnameAnswersZeroAndEntryWrapperAgrees() {
        ByteBuffer out = MemoryUtil.memAlloc(8);
        try {
            long addr = MemoryUtil.memAddress(out);
            DirectGlCaptureBufferQuery.getNamedBufferParameter(
                    0, GL_BUFFER_USAGE, addr, false);
            assertEquals(0, MemoryUtil.memGetInt(addr));
            DirectGlCaptureEntry.getNamedBufferParameter(
                    0, GL_BUFFER_SIZE, addr, false);
            assertEquals(0, MemoryUtil.memGetInt(addr));
            DirectGlCaptureEntry.getNamedBufferParameter(
                    0, GL_BUFFER_SIZE, addr, true);
            assertEquals(0L, MemoryUtil.memGetLong(addr));
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void nullOutPointerIsANoOp() {
        DirectGlCaptureBufferQuery.getNamedBufferParameter(
                0, GL_BUFFER_SIZE, 0L, false);
        DirectGlCaptureEntry.getNamedBufferParameter(
                0, GL_BUFFER_SIZE, 0L, true);
    }

    @Test
    void bufferSizeOfAnUnregisteredNameIsZero() {
        assertEquals(0L, DirectGlCaptureBufferQuery.bufferSize(0));
    }
}
