package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A baked capture freezes its counts and its buffers as one agreement:
 * {@link IndexedDrawBatchBuilder} sizes the shared VBO/EBO from
 * {@code vertexCount * stride} and {@code indexCount * 4}, uploads
 * {@code vertexData} whole, copies {@code indexCount * 4} bytes out of
 * {@code indexData}'s native address with no capacity check, and fills
 * the placeholder only after the GL work. A capture whose halves
 * disagreed used to freeze unchecked - a short {@code indexData} meant
 * a native copy past its end, and a {@code vertexData} disagreeing with
 * the count desynced every later capture's VBO offset.
 */
class IndexedDrawCaptureAgreementContractTest {

    // One vec3 float attribute: stride 12.
    private static AttribLayoutKey layout() {
        return new AttribLayoutKey(new int[] {0}, new int[] {3},
                new int[] {GL11.GL_FLOAT}, new boolean[] {false});
    }

    private static IndexedDrawCapture capture(AttribLayoutKey layoutKey, int vertexCount,
                                              int indexCount, ByteBuffer vertexData,
                                              ByteBuffer indexData,
                                              BatchedIndexedDrawCmd placeholder) {
        return new IndexedDrawCapture(layoutKey, GL11.GL_TRIANGLES, vertexCount, indexCount,
                vertexData, indexData, placeholder);
    }

    @Test
    void aWellFormedCaptureFreezesExactlyAsBefore() {
        AttribLayoutKey layoutKey = layout();
        ByteBuffer vertexData = ByteBuffer.allocate(24);
        ByteBuffer indexData = ByteBuffer.allocate(12);
        BatchedIndexedDrawCmd placeholder = new BatchedIndexedDrawCmd();

        IndexedDrawCapture capture = capture(layoutKey, 2, 3, vertexData, indexData, placeholder);

        assertSame(layoutKey, capture.layoutKey);
        assertEquals(GL11.GL_TRIANGLES, capture.drawMode);
        assertEquals(2, capture.vertexCount);
        assertEquals(3, capture.indexCount);
        assertSame(vertexData, capture.vertexData);
        assertSame(indexData, capture.indexData);
        assertSame(placeholder, capture.placeholder);
    }

    @Test
    void nullHalvesAreRefusedByName() {
        assertThrows(NullPointerException.class, () -> capture(null, 2, 3,
                ByteBuffer.allocate(24), ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
        assertThrows(NullPointerException.class, () -> capture(layout(), 2, 3,
                null, ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
        assertThrows(NullPointerException.class, () -> capture(layout(), 2, 3,
                ByteBuffer.allocate(24), null, new BatchedIndexedDrawCmd()));
        assertThrows(NullPointerException.class, () -> capture(layout(), 2, 3,
                ByteBuffer.allocate(24), ByteBuffer.allocate(12), null));
    }

    @Test
    void nonPositiveCountsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 0, 3,
                ByteBuffer.allocate(0), ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), -1, 3,
                ByteBuffer.allocate(24), ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 2, 0,
                ByteBuffer.allocate(24), ByteBuffer.allocate(0), new BatchedIndexedDrawCmd()));
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 2, -3,
                ByteBuffer.allocate(24), ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
    }

    @Test
    void buffersDisagreeingWithTheCountsAreRefused() {
        // Short vertexData: the builder advances the VBO offset by
        // vertexCount * stride regardless of what was uploaded.
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 2, 3,
                ByteBuffer.allocate(12), ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
        // Long vertexData: the whole buffer is uploaded over the next
        // capture's slot.
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 2, 3,
                ByteBuffer.allocate(36), ByteBuffer.allocate(12), new BatchedIndexedDrawCmd()));
        // Short indexData: the builder copies indexCount * 4 bytes out
        // of its native address with no capacity check.
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 2, 3,
                ByteBuffer.allocate(24), ByteBuffer.allocate(8), new BatchedIndexedDrawCmd()));
        assertThrows(IllegalArgumentException.class, () -> capture(layout(), 2, 3,
                ByteBuffer.allocate(24), ByteBuffer.allocate(16), new BatchedIndexedDrawCmd()));
    }
}
