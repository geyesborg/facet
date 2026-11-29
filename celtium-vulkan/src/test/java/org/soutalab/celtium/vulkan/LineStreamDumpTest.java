package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

/**
 * The line-stream dump (R-134): the reading that decides whether the stream this
 * renderer receives carries the alpha column the static reconstruction says it
 * should. These tests pin the byte reading itself (positions as floats, the colour
 * bytes in memory order with alpha at offset 15 - a packing or byte-order difference
 * in the received stream has to show up verbatim, not normalised away), the bounds
 * (groups and vertices are capped), and the disarmed silence.
 */
final class LineStreamDumpTest {

    @AfterEach
    void disarm() {
        LineStreamDump.setEnabledForTest(false);
        LineStreamDump.resetForTest();
    }

    /** {@return a two-vertex POSITION_COLOR block with known contents}. */
    private static ByteBuffer twoVertexBlock() {
        ByteBuffer block = MemoryUtil.memAlloc(32);
        long address = MemoryUtil.memAddress(block);
        // v0: the fade-in end of the selection strip - black at alpha 102 (0.4 * 255).
        MemoryUtil.memPutFloat(address, 1.5F);
        MemoryUtil.memPutFloat(address + 4, -2.25F);
        MemoryUtil.memPutFloat(address + 8, 3.0F);
        MemoryUtil.memPutByte(address + 12, (byte) 0);
        MemoryUtil.memPutByte(address + 13, (byte) 0);
        MemoryUtil.memPutByte(address + 14, (byte) 0);
        MemoryUtil.memPutByte(address + 15, (byte) 102);
        // v1: the fade-out end - alpha 0, with distinct colour bytes so a swapped or
        // shifted read cannot accidentally match.
        MemoryUtil.memPutFloat(address + 16, 4.0F);
        MemoryUtil.memPutFloat(address + 20, 5.0F);
        MemoryUtil.memPutFloat(address + 24, 6.0F);
        MemoryUtil.memPutByte(address + 28, (byte) 10);
        MemoryUtil.memPutByte(address + 29, (byte) 20);
        MemoryUtil.memPutByte(address + 30, (byte) 30);
        MemoryUtil.memPutByte(address + 31, (byte) 0);
        return block;
    }

    @Test
    void disarmedDumpRecordsNothing() {
        ByteBuffer block = twoVertexBlock();
        try {
            LineStreamDump.resetForTest();
            LineStreamDump.setEnabledForTest(false);

            LineStreamDump.noteLineBatch(3, 2, 16, MemoryUtil.memAddress(block), "depthTest=1");

            assertEquals(0, LineStreamDump.groupsForTest(),
                    "a disarmed dump counts no batches");
        } finally {
            MemoryUtil.memFree(block);
        }
    }

    @Test
    void vertexBytesAreReadVerbatim() {
        ByteBuffer block = twoVertexBlock();
        try {
            String formatted = LineStreamDump.formatVertices(MemoryUtil.memAddress(block), 16, 2);

            assertTrue(formatted.contains("v0=(1.5,-2.25,3.0,0,0,0,102)"),
                    "the first vertex reads as written, alpha at byte 15: " + formatted);
            assertTrue(formatted.contains("v1=(4.0,5.0,6.0,10,20,30,0)"),
                    "the second vertex reads as written, colour bytes in memory order: " + formatted);
        } finally {
            MemoryUtil.memFree(block);
        }
    }

    @Test
    void groupCapBinds() {
        ByteBuffer block = twoVertexBlock();
        try {
            LineStreamDump.resetForTest();
            LineStreamDump.setEnabledForTest(true);

            for (int i = 0; i < LineStreamDump.MAX_GROUPS + 5; i++) {
                LineStreamDump.noteLineBatch(3, 2, 16, MemoryUtil.memAddress(block), "depthTest=1");
            }

            assertEquals(LineStreamDump.MAX_GROUPS, LineStreamDump.groupsForTest(),
                    "dumped batches stop at the bound, however many are offered");
        } finally {
            MemoryUtil.memFree(block);
        }
    }

    @Test
    void vertexCapTruncatesWithACount() {
        int vertices = LineStreamDump.MAX_VERTICES;
        ByteBuffer block = MemoryUtil.memAlloc(vertices * 16);
        try {
            String formatted = LineStreamDump.formatVertices(
                    MemoryUtil.memAddress(block), 16, vertices + 3);

            assertTrue(formatted.contains("v" + (vertices - 1) + "=("),
                    "the last in-bound vertex is shown");
            assertTrue(formatted.endsWith("+3more"),
                    "the truncated tail is counted, not silently dropped: " + formatted);
        } finally {
            MemoryUtil.memFree(block);
        }
    }
}
