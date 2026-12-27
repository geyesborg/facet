package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link IndexedDrawBatchBuilder#add} trusted its entry: a null capture
 * made {@code isEmpty()} answer false for a builder holding no draw and
 * died unnamed in {@code build()}/the recorder's {@code free()}, and the
 * same capture added twice was packed twice by {@code build()} while its
 * single placeholder was filled twice - repointing it at the second copy
 * (or failing the commit after the first fill, leaving the placeholder
 * aimed at a batch the failure path deletes). Both now refuse by name at
 * record time; distinct captures still record in order.
 */
class IndexedDrawBatchBuilderAddGuardContractTest {

    private static IndexedDrawCapture capture(int drawMode) {
        AttribLayoutKey layout = new AttribLayoutKey(
                new int[]{0}, new int[]{3}, new int[]{0x1406}, new boolean[]{false});
        return new IndexedDrawCapture(layout, drawMode, 3, 3,
                ByteBuffer.allocate(3 * layout.stride()), ByteBuffer.allocate(3 * 4),
                new BatchedIndexedDrawCmd());
    }

    @Test
    void nullCaptureRefusesByNameAndRecordsNothing() {
        IndexedDrawBatchBuilder builder = new IndexedDrawBatchBuilder();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> builder.add(null));
        assertTrue(e.getMessage().contains("must not be null"), e.getMessage());
        assertTrue(builder.isEmpty());
        assertEquals(List.of(), builder.getCaptures());
    }

    @Test
    void sameCaptureTwiceRefusesByNameAndKeepsOneEntry() {
        IndexedDrawBatchBuilder builder = new IndexedDrawBatchBuilder();
        IndexedDrawCapture only = capture(4);
        builder.add(only);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> builder.add(only));
        assertTrue(e.getMessage().contains("already recorded"), e.getMessage());
        assertEquals(List.of(only), builder.getCaptures(),
                "the refused second add must not pack or fill the capture twice");
    }

    @Test
    void distinctCapturesStillRecordInOrder() {
        IndexedDrawBatchBuilder builder = new IndexedDrawBatchBuilder();
        IndexedDrawCapture first = capture(4);
        IndexedDrawCapture second = capture(4);
        builder.add(first);
        builder.add(second);

        assertFalse(builder.isEmpty());
        assertEquals(List.of(first, second), builder.getCaptures());
    }
}
