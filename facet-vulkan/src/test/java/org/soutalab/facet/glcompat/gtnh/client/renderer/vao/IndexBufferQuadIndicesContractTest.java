package org.soutalab.facet.glcompat.gtnh.client.renderer.vao;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Quad indices were always built as GL_UNSIGNED_SHORT, so a vertex range
 * crossing 65536 vertices (a display-list format group accumulates its start
 * across draws) wrapped its later indices onto the first vertices instead of
 * naming its own. The buffer now widens to GL_UNSIGNED_INT exactly when the
 * highest emitted index no longer fits, and the draw reads the type from the
 * buffer holding the indices.
 */
class IndexBufferQuadIndicesContractTest {

    private static int[] readShorts(ByteBuffer data) {
        ByteBuffer view = data.duplicate().order(ByteOrder.nativeOrder());
        int[] values = new int[view.remaining() / 2];
        for (int i = 0; i < values.length; i++) {
            values[i] = Short.toUnsignedInt(view.getShort(i * 2));
        }
        return values;
    }

    private static int[] readInts(ByteBuffer data) {
        ByteBuffer view = data.duplicate().order(ByteOrder.nativeOrder());
        int[] values = new int[view.remaining() / 4];
        for (int i = 0; i < values.length; i++) {
            values[i] = view.getInt(i * 4);
        }
        return values;
    }

    private static void assertValues(int[] expected, int[] actual) {
        assertEquals(expected.length, actual.length, "index count");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], actual[i], "index " + i);
        }
    }

    @Test
    void narrowRangeStaysUnsignedShortWithTheSameIndices() {
        assertEquals(GL11.GL_UNSIGNED_SHORT, IndexBuffer.indexTypeFor(0, 8));
        ByteBuffer data = IndexBuffer.createQuadEBOBuffer(0, 8);
        try {
            assertEquals(24, data.remaining());
            assertValues(new int[] {0, 1, 2, 2, 3, 0, 4, 5, 6, 6, 7, 4}, readShorts(data));
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    @Test
    void highestShortIndexStillFits() {
        // Vertices 65532..65535: the highest emitted index is exactly 0xFFFF.
        assertEquals(GL11.GL_UNSIGNED_SHORT, IndexBuffer.indexTypeFor(65532, 65536));
        ByteBuffer data = IndexBuffer.createQuadEBOBuffer(65532, 65536);
        try {
            assertEquals(12, data.remaining());
            assertValues(new int[] {65532, 65533, 65534, 65534, 65535, 65532}, readShorts(data));
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    @Test
    void rangeCrossingTheShortLimitWidensInsteadOfWrapping() {
        // The second quad starts at vertex 65536, which a short index names
        // as vertex 0. The widened buffer must name 65536 itself.
        assertEquals(GL11.GL_UNSIGNED_INT, IndexBuffer.indexTypeFor(65532, 65540));
        assertEquals(GL11.GL_UNSIGNED_INT, IndexBuffer.indexTypeFor(65536, 65540));
        ByteBuffer data = IndexBuffer.createQuadEBOBuffer(65532, 65540);
        try {
            assertEquals(48, data.remaining());
            assertValues(new int[] {
                    65532, 65533, 65534, 65534, 65535, 65532,
                    65536, 65537, 65538, 65538, 65539, 65536}, readInts(data));
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    @Test
    void trailingPartialQuadDoesNotWidenOrEmit() {
        // Only whole quads emit indices: vertices past the last whole quad
        // are never named, so they cannot force the wide form.
        assertEquals(GL11.GL_UNSIGNED_SHORT, IndexBuffer.indexTypeFor(65532, 65539));
        ByteBuffer data = IndexBuffer.createQuadEBOBuffer(65532, 65539);
        try {
            assertEquals(12, data.remaining());
            assertValues(new int[] {65532, 65533, 65534, 65534, 65535, 65532}, readShorts(data));
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    @Test
    void emptyRangeIsAnEmptyShortBuffer() {
        assertEquals(GL11.GL_UNSIGNED_SHORT, IndexBuffer.indexTypeFor(0, 0));
        assertEquals(GL11.GL_UNSIGNED_SHORT, IndexBuffer.indexTypeFor(70000, 70000));
        ByteBuffer data = IndexBuffer.createQuadEBOBuffer(70000, 70000);
        try {
            assertEquals(0, data.remaining());
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    @Test
    void invalidRangesRefuseBeforeAllocating() {
        assertThrows(IllegalArgumentException.class, () -> IndexBuffer.indexTypeFor(-4, 4));
        assertThrows(IllegalArgumentException.class, () -> IndexBuffer.indexTypeFor(8, 4));
        assertThrows(IllegalArgumentException.class, () -> IndexBuffer.createQuadEBOBuffer(-4, 4));
        assertThrows(IllegalArgumentException.class, () -> IndexBuffer.createQuadEBOBuffer(8, 4));
        // A range whose index bytes overflow an int allocation refuses by
        // name instead of wrapping the allocation size negative.
        assertThrows(IllegalArgumentException.class,
                () -> IndexBuffer.createQuadEBOBuffer(0, Integer.MAX_VALUE));
    }
}
