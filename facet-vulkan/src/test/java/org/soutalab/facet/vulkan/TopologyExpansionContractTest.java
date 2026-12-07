package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.recording.ImmediateModeRecorder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The topology expansion contract (0.3 harvest S5-T03, the expansion half), in the current
 * emitter's vocabulary.
 * <p>
 * The 0.3 form pinned {@code VulkanImmediateDrawer.expandIndices}; the expansion now lives in
 * {@link TopologyIndexEmitter}, and the rules are the same rules: a mode whose vertex count cannot
 * form whole primitives is refused (count -1) rather than silently truncated, and the expansion
 * itself - fan centre reuse, strip alternation, loop closure, quad triangulation - writes exactly
 * the recorded index sequences. The element-index decode half is pinned at
 * {@link ImmediateModeRecorder#readIndex}: the width the caller's buffer declares is the width the
 * indices are read at.
 */
class TopologyExpansionContractTest {

    /** Runs the emitter into a fresh native buffer and reads the uint32 sequence back. */
    private static int[] expand(int glMode, int vertexCount, int baseVertex) {
        int count = TopologyIndexEmitter.indexCount(glMode, vertexCount);
        if (count < 0) {
            return null;
        }
        long address = MemoryUtil.nmemAlloc((long) count * Integer.BYTES);
        try {
            int written = TopologyIndexEmitter.writeIndices(glMode, vertexCount, baseVertex, address);
            assertEquals(count, written, "the writer and the counter agree");
            int[] indices = new int[count];
            for (int i = 0; i < count; i++) {
                indices[i] = MemoryUtil.memGetInt(address + (long) i * Integer.BYTES);
            }
            return indices;
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    @Test
    void wholePrimitiveCountsAreRefusedNotTruncated() {
        assertEquals(-1, TopologyIndexEmitter.indexCount(GL11.GL_QUADS, 5),
                "five vertices are not whole quads");
        assertEquals(-1, TopologyIndexEmitter.indexCount(GL11.GL_LINES, 5),
                "an odd line count drops a vertex silently if it is truncated instead");
        assertEquals(-1, TopologyIndexEmitter.indexCount(GL11.GL_TRIANGLE_STRIP, 1));
        assertEquals(-1, TopologyIndexEmitter.indexCount(GL11.GL_POLYGON, 2));
        assertEquals(0, TopologyIndexEmitter.indexCount(GL11.GL_QUADS, 0),
                "an empty run is empty, not an error");
    }

    @Test
    void theExpansionSequencesAreTheRecordedOnes() {
        assertArrayEquals(new int[] {0, 1, 2, 3}, expand(GL11.GL_LINES, 4, 0));
        assertArrayEquals(new int[] {0, 1, 1, 2, 2, 3}, expand(GL11.GL_LINE_STRIP, 4, 0));
        assertArrayEquals(new int[] {0, 1, 1, 2, 2, 3, 3, 0}, expand(GL11.GL_LINE_LOOP, 4, 0),
                "a loop closes back to its first vertex");
        assertArrayEquals(new int[] {0, 1, 2}, expand(GL11.GL_TRIANGLE_FAN, 3, 0));
        assertArrayEquals(new int[] {0, 1, 2, 0, 2, 3}, expand(GL11.GL_TRIANGLE_FAN, 4, 0),
                "a fan reuses its centre for every triangle");
        assertArrayEquals(new int[] {0, 1, 2, 0, 2, 3, 0, 3, 4}, expand(GL11.GL_TRIANGLE_FAN, 5, 0));
        assertArrayEquals(new int[] {0, 1, 2, 0, 2, 3}, expand(GL11.GL_QUADS, 4, 0),
                "a quad is two triangles on the recorded diagonal");
        assertArrayEquals(new int[] {10, 11, 12, 10, 12, 13}, expand(GL11.GL_QUADS, 4, 10),
                "the base vertex offsets every emitted index");
    }

    @Test
    void elementIndicesAreReadAtTheDeclaredWidth() {
        ByteBuffer bytes = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
        bytes.put(0, (byte) 200);
        assertEquals(200, ImmediateModeRecorder.readIndex(bytes, GL11.GL_UNSIGNED_BYTE, 0, 0),
                "an unsigned byte index is not sign-extended");

        ByteBuffer shorts = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
        shorts.putShort(2, (short) 40000);
        assertEquals(40000, ImmediateModeRecorder.readIndex(shorts, GL11.GL_UNSIGNED_SHORT, 0, 1),
                "an unsigned short index is not sign-extended");

        ByteBuffer ints = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
        ints.putInt(4, 70000);
        assertEquals(70000, ImmediateModeRecorder.readIndex(ints, GL11.GL_UNSIGNED_INT, 0, 1));
    }
}
