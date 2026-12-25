package org.soutalab.facet.vulkan.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The bake cache sizes its slot arrays by {@code cols * rows}, so a
 * geometry whose product overflows {@code int} must be refused at
 * construction like every other bad geometry. Unchecked, 65536x65536
 * wrapped to capacity 0 - a cache that constructed fine and then
 * crashed on its first lookup allocating a slot from an empty table -
 * and other geometries wrapped negative (failing as
 * {@link NegativeArraySizeException}) or to a smaller positive
 * capacity than the geometry names (100000x100000 wrapped to about
 * 1.41 billion slots and died allocating them), instead of the
 * {@link IllegalArgumentException} every other bad geometry gets.
 */
class GuiItemBakeCacheCapacityOverflowContractTest {

    @Test
    void aGeometryWrappingToZeroCapacityIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new GuiItemBakeCache(65536, 65536));
    }

    @Test
    void aGeometryWrappingPastIntCapacityIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new GuiItemBakeCache(100000, 100000));
        assertThrows(IllegalArgumentException.class,
                () -> new GuiItemBakeCache(Integer.MAX_VALUE, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new GuiItemBakeCache(2, Integer.MAX_VALUE));
    }

    @Test
    void ordinaryGeometriesStillConstruct() {
        assertEquals(512, new GuiItemBakeCache().capacity());
        assertEquals(16, new GuiItemBakeCache(4, 4).capacity());
        assertEquals(1, new GuiItemBakeCache(1, 1).capacity());
    }

    @Test
    void nonPositiveGeometriesAreStillRefused() {
        assertThrows(IllegalArgumentException.class, () -> new GuiItemBakeCache(0, 4));
        assertThrows(IllegalArgumentException.class, () -> new GuiItemBakeCache(4, -1));
    }
}
