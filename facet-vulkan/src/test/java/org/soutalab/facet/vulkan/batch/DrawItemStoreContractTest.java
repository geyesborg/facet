package org.soutalab.facet.vulkan.batch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The store is reused across frames and {@code clear()} only resets the size, so
 * the getters must refuse an index outside {@code [0, size)} instead of reading a
 * previous frame's item out of the stale capacity, and {@code append} must refuse
 * an item the plan compiler cannot draw as recorded: a quad range outside the
 * shared index buffer (its {@code firstIndex} would address indices that do not
 * exist), a flag bit no reader defines, or a distance key outside
 * {@code NO_DISTANCE}/{@code 0..0xFFFF} (the rank masks it to 16 bits, so 65536
 * would silently rank as the nearest item and -2 as distanceless). A refused
 * append moves no state. The live route stays valid: negative vertex offsets
 * (the batcher subtracts the item's own quad base), an empty range at the very
 * end of the index buffer, both defined flags together, and the boundary
 * distance keys.
 */
class DrawItemStoreContractTest {

    @Test
    void gettersRefuseStaleCapacityAfterClear() {
        DrawItemStore store = new DrawItemStore(16);
        store.append(111L, -4, 0, 2, 7, 3, DrawItemStore.FLAG_ORDERED, 900);
        store.append(222L, 8, 2, 1, 7, 3, 0);
        assertEquals(111L, store.sortKey(0));
        assertEquals(1, store.quadCount(1));

        store.clear();
        assertEquals(0, store.size());
        // Index 0 and 1 are inside the capacity but name last frame's items.
        assertThrows(IndexOutOfBoundsException.class, () -> store.sortKey(0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.vertexOffset(0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.firstQuad(1));
        assertThrows(IndexOutOfBoundsException.class, () -> store.quadCount(1));
        assertThrows(IndexOutOfBoundsException.class, () -> store.instanceDataIndex(0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.textureSlot(0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.flags(1));
        assertThrows(IndexOutOfBoundsException.class, () -> store.distanceKey(0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.sortKey(-1));

        // The next frame's first item replaces the stale one and reads back.
        store.append(333L, 0, 0, 1, 0, 0, 0);
        assertEquals(333L, store.sortKey(0));
        assertThrows(IndexOutOfBoundsException.class, () -> store.sortKey(1));
    }

    @Test
    void appendRefusesQuadRangeOutsideTheSharedIndexBuffer() {
        DrawItemStore store = new DrawItemStore(16);
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, -1, 1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, -1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 65536, 1, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 65535, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, Integer.MAX_VALUE, 0, 0, 0));
        assertEquals(0, store.size(), "a refused append moves no state");

        // Boundaries stay valid: the full buffer, and an empty range at its end.
        store.append(1L, -262144, 0, 65536, 0, 0, 0);
        store.append(2L, 0, 65536, 0, 0, 0, 0);
        assertEquals(2, store.size());
        assertEquals(65536, store.quadCount(0));
        assertEquals(65536, store.firstQuad(1));
    }

    @Test
    void appendRefusesUnknownFlagsAndAliasingDistanceKeys() {
        DrawItemStore store = new DrawItemStore(16);
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, 1, 0, 0, 4));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, 1, 0, 0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, 1, 0, 0, 0, 65536));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, 1, 0, 0, 0, -2));
        assertThrows(IllegalArgumentException.class,
                () -> store.append(1L, 0, 0, 1, 0, 0, 0, Integer.MAX_VALUE));
        assertEquals(0, store.size(), "a refused append moves no state");

        int both = DrawItemStore.FLAG_ORDERED | DrawItemStore.FLAG_TEXTURE_IN_RECORD;
        store.append(1L, 0, 0, 1, 0, 0, both, DrawSortKey.NO_DISTANCE);
        store.append(2L, 0, 1, 1, 0, 0, both, 0);
        store.append(3L, 0, 2, 1, 0, 0, both, 0xFFFF);
        assertEquals(both, store.flags(0));
        assertEquals(DrawSortKey.NO_DISTANCE, store.distanceKey(0));
        assertEquals(0, store.distanceKey(1));
        assertEquals(0xFFFF, store.distanceKey(2));
    }
}
