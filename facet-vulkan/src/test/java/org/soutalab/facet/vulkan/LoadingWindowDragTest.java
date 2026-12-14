package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.windows.User32;

class LoadingWindowDragTest {
    private static final int[] START = {100, 100, 900, 600};

    @Test
    void theTitleBarMovesTheWholeWindow() {
        assertArrayEquals(new int[] {70, 120, 870, 620},
                LoadingWindowDrag.dragged(User32.HTCAPTION, START, -30, 20));
    }

    @Test
    void anEdgeMovesAloneAndACornerMovesItsTwoEdges() {
        assertArrayEquals(new int[] {100, 100, 950, 600}, LoadingWindowDrag.dragged(User32.HTRIGHT, START, 50, 70));
        assertArrayEquals(new int[] {100, 170, 900, 600}, LoadingWindowDrag.dragged(User32.HTTOP, START, 50, 70));
        assertArrayEquals(new int[] {150, 100, 900, 670},
                LoadingWindowDrag.dragged(User32.HTBOTTOMLEFT, START, 50, 70));
    }

    @Test
    void anEdgeCannotCrossTheOppositeOne() {
        assertArrayEquals(new int[] {700, 100, 900, 600}, LoadingWindowDrag.dragged(User32.HTLEFT, START, 5000, 0));
        assertArrayEquals(new int[] {100, 100, 900, 250}, LoadingWindowDrag.dragged(User32.HTBOTTOM, START, 0, -5000));
    }
}
