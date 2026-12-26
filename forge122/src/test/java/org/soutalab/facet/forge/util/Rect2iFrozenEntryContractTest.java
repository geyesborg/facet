package org.soutalab.facet.forge.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A rectangle froze into the atlas quad tree unchecked: a negative width
 * or height stored silently and then contained nothing, and the
 * containment sums {@code x + width} overflowed int for a rectangle
 * reaching past {@code Integer.MAX_VALUE}, so covered points and fully
 * covered rectangles read as outside. Null copy/containment arguments
 * also surfaced as unnamed {@code NullPointerException}s. The entry now
 * refuses each bad argument by name and compares in long arithmetic;
 * zero width/height stays legal (the empty quad tree).
 */
class Rect2iFrozenEntryContractTest {

    @Test
    void negativeWidthRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Rect2i(0, 0, -1, 16));
        assertEquals("width must not be negative: -1", e.getMessage());
    }

    @Test
    void negativeHeightRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Rect2i(0, 0, 16, -1));
        assertEquals("height must not be negative: -1", e.getMessage());
    }

    @Test
    void nullCopyAndContainmentRefusedByName() {
        NullPointerException copy = assertThrows(NullPointerException.class,
                () -> new Rect2i(null));
        assertEquals("other", copy.getMessage());
        NullPointerException contains = assertThrows(NullPointerException.class,
                () -> new Rect2i(0, 0, 16, 16).contains(null));
        assertEquals("r2", contains.getMessage());
    }

    @Test
    void containmentDoesNotOverflowAtIntEdge() {
        Rect2i edge = new Rect2i(Integer.MAX_VALUE - 3, Integer.MAX_VALUE - 3, 16, 16);
        assertTrue(edge.contains(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertTrue(edge.contains(new Rect2i(Integer.MAX_VALUE - 1, Integer.MAX_VALUE - 1, 8, 8)));
        assertFalse(edge.contains(Integer.MAX_VALUE - 4, Integer.MAX_VALUE));
    }

    @Test
    void validRectAndQuadTreeReadAsBefore() {
        Rect2i rect = new Rect2i(256, 512, 16, 16);
        assertTrue(rect.contains(256, 512));
        assertTrue(rect.contains(271, 527));
        assertFalse(rect.contains(272, 527));
        assertTrue(rect.contains(new Rect2i(260, 516, 4, 4)));
        assertFalse(rect.contains(new Rect2i(268, 516, 8, 4)));
        assertEquals(rect, new Rect2i(rect));
        assertFalse(new Rect2i(0, 0, 0, 0).contains(0, 0));
        QuadTree<String> tree = new QuadTree<>(new Rect2i(0, 0, 1024, 1024), 16,
                List.of("belt"), item -> rect);
        assertSame("belt", tree.find(264, 520));
        assertNull(tree.find(900, 100));
    }
}
