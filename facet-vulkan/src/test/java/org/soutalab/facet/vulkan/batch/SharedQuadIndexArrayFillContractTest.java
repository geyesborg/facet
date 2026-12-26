package org.soutalab.facet.vulkan.batch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The array {@code fill} refuses what the {@code ByteBuffer} overload already refuses: a quad
 * count outside {@code 0..MAX_QUADS} and a destination too small for the pattern, in both
 * cases before writing anything.
 */
class SharedQuadIndexArrayFillContractTest {

    @Test
    void aNegativeQuadCountIsRefusedAndWritesNothing() {
        int[] indices = {7, 7, 7, 7, 7, 7};
        assertThrows(IllegalArgumentException.class, () -> SharedQuadIndex.fill(indices, -1));
        assertArrayEquals(new int[]{7, 7, 7, 7, 7, 7}, indices);
    }

    @Test
    void aQuadCountAboveTheSharedBufferIsRefusedAndWritesNothing() {
        int[] indices = {7, 7, 7, 7, 7, 7};
        assertThrows(IllegalArgumentException.class,
                () -> SharedQuadIndex.fill(indices, SharedQuadIndex.MAX_QUADS + 1));
        assertArrayEquals(new int[]{7, 7, 7, 7, 7, 7}, indices);
    }

    @Test
    void aTooSmallArrayIsRefusedBeforeAnyPartialWrite() {
        int[] indices = {7, 7, 7, 7, 7, 7, 7, 7};
        assertThrows(IllegalArgumentException.class, () -> SharedQuadIndex.fill(indices, 2));
        assertArrayEquals(new int[]{7, 7, 7, 7, 7, 7, 7, 7}, indices);
    }

    @Test
    void aNullArrayIsRefusedEvenForZeroQuads() {
        assertThrows(NullPointerException.class, () -> SharedQuadIndex.fill((int[]) null, 0));
    }

    @Test
    void aValidFillWritesThePatternAndLeavesTheTailAlone() {
        int[] indices = {7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7};
        SharedQuadIndex.fill(indices, 2);
        assertArrayEquals(new int[]{0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7, 7, 7}, indices);
        SharedQuadIndex.fill(indices, 0);
        assertArrayEquals(new int[]{0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7, 7, 7}, indices);
    }
}
