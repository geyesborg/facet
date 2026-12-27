package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link BatchedIndexedDrawCmd#fill} is documented as filling the recorded
 * placeholder once, when its layout group's batch is built, but nothing
 * checked that: a second fill silently replaced the recorded draw, a null
 * batch froze a placeholder {@code execute()} silently skips, and a
 * non-positive count or negative offset went straight to
 * {@code glDrawElements}. The fill now refuses each desync where the draw
 * is frozen; a well-formed single fill is unchanged.
 */
class BatchedIndexedDrawCmdFillContractTest {

    private static IndexedDrawBatch batch() {
        AttribLayoutKey layout = new AttribLayoutKey(
                new int[0], new int[0], new int[0], new boolean[0]);
        return new IndexedDrawBatch(layout, 1, 2);
    }

    @Test
    void wellFormedFillFreezesTheDraw() {
        BatchedIndexedDrawCmd cmd = new BatchedIndexedDrawCmd();
        cmd.fill(batch(), 4, 6, 0x1405, 24L);
        assertEquals(4, cmd.getDrawMode());
        assertEquals(6, cmd.getIndexCount());
        assertEquals(0x1405, cmd.getIndexType());
        assertEquals(24L, cmd.getIndexByteOffset());
    }

    @Test
    void secondFillRefusesAndKeepsTheFirstDraw() {
        BatchedIndexedDrawCmd cmd = new BatchedIndexedDrawCmd();
        cmd.fill(batch(), 4, 6, 0x1405, 0L);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> cmd.fill(batch(), 5, 3, 0x1405, 12L));
        assertTrue(e.getMessage().contains("already filled"), e.getMessage());
        assertEquals(4, cmd.getDrawMode());
        assertEquals(6, cmd.getIndexCount());
        assertEquals(0L, cmd.getIndexByteOffset());
    }

    @Test
    void nullBatchRefusesByName() {
        BatchedIndexedDrawCmd cmd = new BatchedIndexedDrawCmd();
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> cmd.fill(null, 4, 6, 0x1405, 0L));
        assertEquals("batch", e.getMessage());
    }

    @Test
    void nonPositiveCountAndNegativeOffsetRefuse() {
        BatchedIndexedDrawCmd zero = new BatchedIndexedDrawCmd();
        assertThrows(IllegalArgumentException.class,
                () -> zero.fill(batch(), 4, 0, 0x1405, 0L));
        BatchedIndexedDrawCmd negative = new BatchedIndexedDrawCmd();
        assertThrows(IllegalArgumentException.class,
                () -> negative.fill(batch(), 4, -3, 0x1405, 0L));
        BatchedIndexedDrawCmd offset = new BatchedIndexedDrawCmd();
        assertThrows(IllegalArgumentException.class,
                () -> offset.fill(batch(), 4, 6, 0x1405, -4L));
    }
}
