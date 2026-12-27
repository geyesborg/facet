package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link IndexedDrawBatchBuilder#getCaptures()} handed out the builder's
 * own live capture list, so any holder could drop, insert or reorder a
 * recorded capture behind the builder's back - desyncing the placeholders
 * {@code build()} fills and the buffers the recorder's {@code free()}
 * releases from the draws that were actually recorded. The handed-out
 * list is now a live read-only view: contents, record order and later
 * {@code add} visibility are unchanged, writes refuse.
 */
class IndexedDrawBatchBuilderFrozenCapturesContractTest {

    private static IndexedDrawCapture capture(int drawMode) {
        // A real one-vertex capture (vec3 float, stride 12): the capture
        // constructor refuses null halves and counts that disagree with
        // their buffers, so the fixture can no longer freeze nulls.
        return new IndexedDrawCapture(
                new AttribLayoutKey(new int[] {0}, new int[] {3},
                        new int[] {GL11.GL_FLOAT}, new boolean[] {false}),
                drawMode, 1, 1, ByteBuffer.allocate(12), ByteBuffer.allocate(4),
                new BatchedIndexedDrawCmd());
    }

    @Test
    void handedOutCapturesRefuseWritesAndKeepRecordOrder() {
        IndexedDrawBatchBuilder builder = new IndexedDrawBatchBuilder();
        IndexedDrawCapture first = capture(4);
        IndexedDrawCapture second = capture(5);
        builder.add(first);
        builder.add(second);

        List<IndexedDrawCapture> handedOut = builder.getCaptures();
        assertEquals(List.of(first, second), handedOut);
        assertSame(first, handedOut.get(0));
        assertFalse(builder.isEmpty());

        assertThrows(UnsupportedOperationException.class, () -> handedOut.add(capture(6)));
        assertThrows(UnsupportedOperationException.class, () -> handedOut.remove(0));
        assertThrows(UnsupportedOperationException.class, () -> handedOut.set(0, capture(6)));
        assertThrows(UnsupportedOperationException.class, handedOut::clear);

        assertEquals(List.of(first, second), builder.getCaptures(),
                "refused writes must not move the recorded captures");
    }

    @Test
    void viewStaysLiveForLaterAddsAndEmptyStaysEmpty() {
        IndexedDrawBatchBuilder builder = new IndexedDrawBatchBuilder();
        List<IndexedDrawCapture> handedOut = builder.getCaptures();
        assertTrue(handedOut.isEmpty());
        assertTrue(builder.isEmpty());

        IndexedDrawCapture only = capture(4);
        builder.add(only);

        assertEquals(List.of(only), handedOut,
                "a view grabbed before recording ends still sees later adds");
        assertThrows(UnsupportedOperationException.class, handedOut::clear);
        assertEquals(List.of(only), builder.getCaptures());
    }
}
