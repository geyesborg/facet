package org.soutalab.facet.impl.font;

import java.util.Arrays;

/**
 * The font atlas's page placement (issue #429 section 11: "font atlas compact").
 * <p>
 * The atlas used to be a fixed 16x16 grid of {@code unicodeDim} page cells plus an ASCII strip, regardless
 * of how many pages the loaded resource packs actually ship. Vanilla ships 16 pages, a Japanese-capable pack
 * ships on the order of 60, and a modpack that adds one sheet ships 17 - every one of them paid for 256
 * cells. At the vanilla page size that is a 4096 x 4224 raster: 69.2 MB of heap and a 200 ms upload, for a
 * sheet whose useful area is a fraction of it.
 * <p>
 * This class packs the pages that exist and leaves one blank cell for the pages that do not. It is a pure
 * function of "which pages are present" and the cell sizes, so the layout is unit-testable without a
 * resource manager or a GL context, and the atlas and its diagnostic dump agree by construction.
 * <p>
 * Layout: present pages in ascending page order, row-major in a grid of {@link #columns()} columns, then the
 * ASCII sheet in a strip below the page grid at {@link #asciiOriginY()}. One extra cell is reserved after the
 * present pages as the shared blank cell - a glyph on a page no pack ships maps there, exactly as the
 * per-page path drew nothing for it, and the shared cell keeps that decision independent of the page number.
 */
public final class FacetFontAtlasPacking {

    /** The widest page grid this atlas will build; the fixed layout's own width, kept as the ceiling. */
    public static final int MAX_COLUMNS = 16;

    /** Every unicode page number a glyph can name: {@code ch >> 8} of a UTF-16 code unit. */
    public static final int PAGE_COUNT = 256;

    private final int unicodeDim;
    private final int asciiDim;
    private final int columns;
    private final int rows;
    private final int presentPages;
    private final int blankCell;
    private final boolean[] shipped = new boolean[PAGE_COUNT];
    private final int[] cell = new int[PAGE_COUNT];

    private FacetFontAtlasPacking(int unicodeDim, int asciiDim, int columns, int rows, int presentPages,
            int blankCell) {
        this.unicodeDim = unicodeDim;
        this.asciiDim = asciiDim;
        this.columns = columns;
        this.rows = rows;
        this.presentPages = presentPages;
        this.blankCell = blankCell;
    }

    /**
     * Plans a layout for the pages a resource manager serves.
     *
     * @param unicodeDim page cell edge length in pixels (vanilla 256)
     * @param asciiDim   ASCII sheet edge length in pixels (vanilla 128)
     * @param present    {@code present[page]} says whether page {@code page} has a sheet; entries past
     *                   {@link #PAGE_COUNT} are ignored
     */
    public static FacetFontAtlasPacking plan(int unicodeDim, int asciiDim, boolean[] present) {
        int dim = Math.max(1, unicodeDim);
        int ascii = Math.max(1, asciiDim);
        int count = 0;
        for (int page = 0; page < PAGE_COUNT; page++) {
            if (present != null && page < present.length && present[page]) {
                count++;
            }
        }
        // Reserve one shared blank cell whenever at least one page is absent so absent-page glyphs never
        // alias onto the ASCII strip (e.g., when count is a perfect square such as vanilla's 16 pages).
        int totalCells = count < PAGE_COUNT ? count + 1 : PAGE_COUNT;
        // Square-ish grid: the smallest column count whose rows cover the pages (plus the blank cell when
        // needed), ceilinged by the fixed layout's own width.
        int columns = Math.max(1, Math.min(MAX_COLUMNS, (int) Math.ceil(Math.sqrt(totalCells))));
        int rows = Math.max(1, (totalCells + columns - 1) / columns);
        FacetFontAtlasPacking packing = new FacetFontAtlasPacking(dim, ascii, columns, rows, count, count);
        int next = 0;
        for (int page = 0; page < PAGE_COUNT; page++) {
            if (present != null && page < present.length && present[page]) {
                packing.shipped[page] = true;
                packing.cell[page] = next++;
            } else {
                packing.cell[page] = packing.blankCell;
            }
        }
        return packing;
    }

    /**
     * The fixed 16x16 grid the atlas built before compaction, for probes and for tests that reproduce the old
     * geometry. Every page is "present", so every glyph keeps the coordinates it had.
     */
    public static FacetFontAtlasPacking fullGrid(int unicodeDim, int asciiDim) {
        boolean[] all = new boolean[PAGE_COUNT];
        Arrays.fill(all, true);
        return plan(unicodeDim, asciiDim, all);
    }

    public int unicodeDim() {
        return unicodeDim;
    }

    public int asciiDim() {
        return asciiDim;
    }

    public int columns() {
        return columns;
    }

    public int rows() {
        return rows;
    }

    public int presentPageCount() {
        return presentPages;
    }

    public int atlasWidth() {
        return Math.max(columns * unicodeDim, asciiDim);
    }

    public int atlasHeight() {
        return rows * unicodeDim + asciiDim;
    }

    /** {@return the y origin of the ASCII sheet's strip, below the page grid}. */
    public int asciiOriginY() {
        return rows * unicodeDim;
    }

    /** {@return the atlas heap footprint in bytes for {@code bytesPerPixel}}. */
    public long imageBytes(int bytesPerPixel) {
        return (long) atlasWidth() * atlasHeight() * Math.max(1, bytesPerPixel);
    }

    /** {@return whether a pack ships {@code page} (a page that is not shipped maps to the blank cell)}. */
    public boolean shipped(int page) {
        return page >= 0 && page < PAGE_COUNT && shipped[page];
    }

    /** {@return the cell index {@code page} is drawn in; the blank cell's index for an absent page}. */
    public int cellOf(int page) {
        return page >= 0 && page < PAGE_COUNT ? cell[page] : blankCell;
    }

    /** {@return the index of the shared blank cell (the cell after the last present page)}. */
    public int blankCell() {
        return blankCell;
    }

    /** {@return the x origin of {@code page}'s cell, or the blank cell's when no pack ships that page}. */
    public int pageOriginX(int page) {
        return (cellOf(page) % columns) * unicodeDim;
    }

    /** {@return the y origin of {@code page}'s cell, or the blank cell's when no pack ships that page}. */
    public int pageOriginY(int page) {
        return (cellOf(page) / columns) * unicodeDim;
    }

    @Override
    public String toString() {
        return "atlasPacking pages=" + presentPages + " grid=" + columns + "x" + rows
                + " cell=" + unicodeDim + " ascii=" + asciiDim
                + " size=" + atlasWidth() + "x" + atlasHeight();
    }
}
