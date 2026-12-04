package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The atlas compaction's layout contract (issue #429 section 11). Every invariant the rasteriser, the UV
 * helpers and the page remaps rely on is pinned here, because a wrong cell is a glyph drawn from another
 * glyph's pixels.
 */
class FacetFontAtlasPackingTest {

    private static final int PAGE = 256;
    private static final int ASCII = 128;

    private static boolean[] pages(int... pages) {
        boolean[] present = new boolean[FacetFontAtlasPacking.PAGE_COUNT];
        for (int page : pages) {
            present[page] = true;
        }
        return present;
    }

    @Test
    void theVanillaPageSetCompactsFarBelowTheFullSixteenBySixteenWhileKeepingBlankCellAboveAscii() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, pages(
                0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15));

        assertEquals(16, packing.presentPageCount());
        // 16 shipped pages + 1 shared blank cell = 17 cells -> 5x4 grid (blank cell stays above the ASCII strip).
        assertEquals(5, packing.columns());
        assertEquals(4, packing.rows());
        assertEquals(5 * PAGE, packing.atlasWidth());
        assertEquals(4 * PAGE + ASCII, packing.atlasHeight());
        assertEquals(4 * PAGE, packing.asciiOriginY());
        assertTrue(packing.pageOriginY(16) + PAGE <= packing.asciiOriginY(),
                "blank cell must not overlap the ASCII strip even for a perfect-square page count");
        // 1280 x 1152 at four bytes a pixel against the fixed layout's 4096 x 4224: less than a tenth of the heap.
        assertTrue(packing.imageBytes(4) * 10 < FacetFontAtlasPacking.fullGrid(PAGE, ASCII).imageBytes(4));
    }

    @Test
    void theFullPageSetReproducesTheOldGridGeometry() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.fullGrid(PAGE, ASCII);

        assertEquals(256, packing.presentPageCount());
        assertEquals(16, packing.columns());
        assertEquals(16, packing.rows());
        assertEquals(16 * PAGE, packing.atlasWidth());
        assertEquals(16 * PAGE + ASCII, packing.atlasHeight());
        for (int page = 0; page < 256; page++) {
            assertEquals((page & 15) * PAGE, packing.pageOriginX(page), "page " + page + " x");
            assertEquals((page >> 4) * PAGE, packing.pageOriginY(page), "page " + page + " y");
        }
    }

    @Test
    void everyShippedPageGetsItsOwnCellAndNoTwoOverlap() {
        boolean[] present = pages(0, 3, 7, 17, 42, 100, 200, 255);
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, present);

        Set<Long> cells = new HashSet<>();
        for (int page = 0; page < 256; page++) {
            if (!present[page]) {
                continue;
            }
            assertTrue(packing.shipped(page), "page " + page + " is shipped");
            int x = packing.pageOriginX(page);
            int y = packing.pageOriginY(page);
            assertTrue(x >= 0 && x + PAGE <= packing.atlasWidth(), "page " + page + " inside the width");
            assertTrue(y >= 0 && y + PAGE <= packing.asciiOriginY(), "page " + page + " above the ASCII strip");
            assertEquals(0, x % PAGE, "cells are page-aligned");
            assertEquals(0, y % PAGE, "cells are page-aligned");
            assertTrue(cells.add(((long) x << 32) | (y & 0xFFFFFFFFL)), "page " + page + " shares a cell");
        }
        assertEquals(presentCount(present), cells.size());
    }

    @Test
    void everyAbsentPageSharesTheBlankCellOutsideTheShippedCells() {
        boolean[] present = pages(2, 5, 9);
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, present);

        int blankX = packing.pageOriginX(0);
        int blankY = packing.pageOriginY(0);
        assertFalse(packing.shipped(0));
        for (int page = 0; page < 256; page++) {
            if (present[page]) {
                continue;
            }
            assertEquals(blankX, packing.pageOriginX(page), "page " + page + " x");
            assertEquals(blankY, packing.pageOriginY(page), "page " + page + " y");
        }
        // The blank cell is inside the grid and is not one of the shipped pages' cells.
        assertTrue(blankX >= 0 && blankX + PAGE <= packing.atlasWidth());
        assertTrue(blankY >= 0 && blankY + PAGE <= packing.asciiOriginY());
        for (int page = 0; page < 256; page++) {
            if (present[page]) {
                assertNotEquals(blankX == packing.pageOriginX(page) && blankY == packing.pageOriginY(page), true,
                        "the blank cell must not be a shipped page's cell");
            }
        }
    }

    @Test
    void anEmptyPageSetStillBuildsAUsableOneCellAtlas() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, new boolean[0]);

        assertEquals(0, packing.presentPageCount());
        assertEquals(1, packing.columns());
        assertEquals(1, packing.rows());
        assertEquals(PAGE, packing.atlasWidth());
        assertEquals(PAGE + ASCII, packing.atlasHeight());
        assertEquals(0, packing.pageOriginX(0));
        assertFalse(packing.shipped(0));
    }

    @Test
    void aSinglePageDoesNotReserveASixteenColumnStrip() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, pages(0));

        // 1 shipped page + 1 shared blank cell = 2 cells -> 2x1 grid.
        assertEquals(2, packing.columns());
        assertEquals(1, packing.rows());
        assertEquals(2 * PAGE, packing.atlasWidth());
        assertEquals(0, packing.pageOriginX(0));
        assertEquals(0, packing.pageOriginY(0));
        assertEquals(PAGE, packing.pageOriginX(1));
        assertEquals(0, packing.pageOriginY(1));
        assertTrue(packing.pageOriginY(1) + PAGE <= packing.asciiOriginY());
        assertTrue(packing.shipped(0));
    }

    @Test
    void theGridNeverExceedsTheFixedWidthAndCoversEveryPage() {
        boolean[] all = new boolean[FacetFontAtlasPacking.PAGE_COUNT];
        java.util.Arrays.fill(all, true);
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, all);

        assertTrue(packing.columns() <= FacetFontAtlasPacking.MAX_COLUMNS);
        assertTrue(packing.columns() * packing.rows() >= packing.presentPageCount(),
                "every shipped page has a cell");
    }

    @Test
    void theCellSizeDrivesTheAtlasAndNotAHardcodedOne() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(128, 64, pages(0, 1, 2, 3));

        // 4 shipped pages + 1 shared blank cell = 5 cells -> 3x2 grid.
        assertEquals(3, packing.columns());
        assertEquals(2, packing.rows());
        assertEquals(3 * 128, packing.atlasWidth());
        assertEquals(2 * 128 + 64, packing.asciiOriginY() + 64);
        assertEquals(256, packing.asciiOriginY());
        assertTrue(packing.pageOriginY(4) + 128 <= packing.asciiOriginY());
    }

    @Test
    void hdAsciiSheetWidensAtlasInsteadOfClipping() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(128, 1024, pages(0));

        assertEquals(1024, packing.atlasWidth());
        assertEquals(128 + 1024, packing.atlasHeight());
    }

    @Test
    void originLookupsOutsideThePageRangeReturnNothingRatherThanThrowing() {
        FacetFontAtlasPacking packing = FacetFontAtlasPacking.plan(PAGE, ASCII, pages(4));
        // A char's page is always 0..255, but the guard is part of the contract for probe callers.
        assertEquals(packing.pageOriginX(0), packing.pageOriginX(-1));
        assertEquals(packing.pageOriginX(0), packing.pageOriginX(999));
        assertFalse(packing.shipped(999));
    }

    private static int presentCount(boolean[] present) {
        int count = 0;
        for (boolean value : present) {
            if (value) {
                count++;
            }
        }
        return count;
    }
}
