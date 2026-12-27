package org.soutalab.facet.forge.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Zero width/height is legal (the empty quad tree), but rectangle
 * containment compared the last covered pixel, which for an empty
 * rectangle is one step before its origin. An empty rectangle therefore
 * read as contained in the interior of a bounds rectangle yet not on
 * its left or top edge, and an empty rectangle did not contain itself,
 * so the quad tree filed the same empty entry at different depths
 * depending only on where it sat. Containment now compares edges.
 */
class Rect2iEmptyContainmentContractTest {

    private final Rect2i bounds = new Rect2i(0, 0, 16, 16);

    @Test
    void emptyRectangleOnEveryEdgeIsContained() {
        assertTrue(bounds.contains(new Rect2i(0, 0, 0, 0)));
        assertTrue(bounds.contains(new Rect2i(0, 8, 0, 0)));
        assertTrue(bounds.contains(new Rect2i(8, 0, 0, 0)));
        assertTrue(bounds.contains(new Rect2i(16, 16, 0, 0)));
        assertTrue(bounds.contains(new Rect2i(8, 8, 0, 0)));
    }

    @Test
    void emptyRectangleContainsItself() {
        assertTrue(new Rect2i(0, 0, 0, 0).contains(new Rect2i(0, 0, 0, 0)));
        assertTrue(new Rect2i(5, 5, 0, 4).contains(new Rect2i(5, 5, 0, 4)));
    }

    @Test
    void emptyRectangleOutsideIsNotContained() {
        assertFalse(bounds.contains(new Rect2i(-1, 8, 0, 0)));
        assertFalse(bounds.contains(new Rect2i(8, -1, 0, 0)));
        assertFalse(bounds.contains(new Rect2i(17, 8, 0, 0)));
        assertFalse(bounds.contains(new Rect2i(8, 17, 0, 0)));
    }

    @Test
    void nonEmptyContainmentReadsAsBefore() {
        assertTrue(bounds.contains(new Rect2i(0, 0, 16, 16)));
        assertTrue(bounds.contains(new Rect2i(15, 15, 1, 1)));
        assertFalse(bounds.contains(new Rect2i(15, 15, 2, 1)));
        assertFalse(bounds.contains(new Rect2i(-1, 0, 16, 16)));
        assertFalse(new Rect2i(0, 0, 0, 0).contains(new Rect2i(0, 0, 1, 1)));
        Rect2i edge = new Rect2i(Integer.MAX_VALUE - 3, Integer.MAX_VALUE - 3, 16, 16);
        assertTrue(edge.contains(new Rect2i(Integer.MAX_VALUE - 1, Integer.MAX_VALUE - 1, 8, 8)));
        assertTrue(edge.contains(new Rect2i(Integer.MAX_VALUE - 3, Integer.MAX_VALUE - 3, 0, 0)));
    }
}
