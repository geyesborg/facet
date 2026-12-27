package org.soutalab.facet.glcompat.recording;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.recording.commands.AttribLayoutKey;
import org.soutalab.facet.glcompat.recording.commands.IndexedDrawBatch;

/**
 * {@code CompiledDisplayList} retained the caller's complex-object array
 * and indexed-batch list and handed both out live. {@code render()}
 * replays the complex objects by index and {@code delete()} releases
 * exactly the commands and batches held, so a producer or holder
 * mutating a retained table would move replay and skip cleanup (a
 * cleared batch list leaks the shared VAO/VBO/EBO triples). Contents
 * are unchanged; null stays null for {@code EMPTY} and the null checks
 * in render/delete.
 */
class CompiledDisplayListFrozenTablesContractTest {

    private static AttribLayoutKey layout() {
        return new AttribLayoutKey(new int[] {0}, new int[] {3},
                new int[] {GL11.GL_FLOAT}, new boolean[] {false});
    }

    @Test
    void tablesIgnoreProducerWritesAndRefuseHolderMutation() {
        Object first = new Object();
        Object second = new Object();
        Object[] complex = {first, second};
        IndexedDrawBatch batch = new IndexedDrawBatch(layout(), 11, 22);
        List<IndexedDrawBatch> batches = new ArrayList<>(List.of(batch));
        CompiledDisplayList list =
                new CompiledDisplayList(null, complex, null, batches, null);

        complex[0] = null;
        batches.clear();
        assertArrayEquals(new Object[] {first, second}, list.getComplexObjects());
        assertEquals(List.of(batch), list.getIndexedBatches());

        Object[] handedOut = list.getComplexObjects();
        handedOut[1] = null;
        assertArrayEquals(new Object[] {first, second}, list.getComplexObjects());

        assertThrows(UnsupportedOperationException.class,
                () -> list.getIndexedBatches().add(new IndexedDrawBatch(layout(), 33, 44)));
        assertThrows(UnsupportedOperationException.class,
                () -> list.getIndexedBatches().clear());
        assertEquals(List.of(batch), list.getIndexedBatches());
    }

    @Test
    void nullAndEmptyTablesKeepTheirShape() {
        CompiledDisplayList nulls =
                new CompiledDisplayList(null, null, null, null, null);
        assertNull(nulls.getComplexObjects());
        assertNull(nulls.getIndexedBatches());

        assertNull(CompiledDisplayList.EMPTY.getComplexObjects());
        assertTrue(CompiledDisplayList.EMPTY.getIndexedBatches().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> CompiledDisplayList.EMPTY.getIndexedBatches()
                        .add(new IndexedDrawBatch(layout(), 11, 22)));
    }
}
