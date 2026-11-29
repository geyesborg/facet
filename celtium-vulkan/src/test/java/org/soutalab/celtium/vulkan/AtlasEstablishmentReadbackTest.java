package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract of the atlas establishment readback's per-cell comparison: the pure half that
 * decides, for one mip level, which sprite rectangles' device content diverges from the
 * capture store's surface and which carry the missing pattern. The device half (the actual
 * readback at establishment) is exercised by the leg; what must not drift is the comparison
 * semantics - the census convention for placing rectangles (index 0 is not a sprite, UV
 * rounded into the level extent, out-of-bounds rectangles unevaluated) and the flag rule
 * (diverged hash, or the missing pattern on either side).
 */
class AtlasEstablishmentReadbackTest {

    /** Atlas 64x64, 16px cells: idx1 = cell (0,0), idx2 = cell (1,0); idx0 is not a sprite. */
    private static final float[] RECTS = {
            0.0f, 0.0f, 1.0f, 1.0f,
            0.0f, 0.0f, 0.25f, 0.25f,
            0.25f, 0.0f, 0.25f, 0.25f,
            0.5f, 0.0f, 0.0f, 0.25f,
            0.9f, 0.0f, 0.25f, 0.25f,
    };

    /** A 64x64 RGBA8 surface of one colour, with the given pixel range overwritten per pixel. */
    private static ByteBuffer surface(int[] rgba) {
        ByteBuffer buffer = ByteBuffer.allocate(64 * 64 * 4);
        for (int i = 0; i < 64 * 64; i++) {
            buffer.put((byte) rgba[0]).put((byte) rgba[1]).put((byte) rgba[2]).put((byte) rgba[3]);
        }
        buffer.flip();
        return buffer;
    }

    /** Overwrites the 16x16 cell at (cellU, cellV) of a 64-wide surface, per pixel index in the cell. */
    private static void fillCell(ByteBuffer surface, int cellU, int cellV,
                                 java.util.function.IntFunction<int[]> pixel) {
        for (int row = 0; row < 16; row++) {
            for (int col = 0; col < 16; col++) {
                int[] rgba = pixel.apply(row * 16 + col);
                int offset = ((cellV * 16 + row) * 64 + (cellU * 16 + col)) * 4;
                surface.put(offset, (byte) rgba[0]);
                surface.put(offset + 1, (byte) rgba[1]);
                surface.put(offset + 2, (byte) rgba[2]);
                surface.put(offset + 3, (byte) rgba[3]);
            }
        }
    }

    @Test
    void identicalSurfacesHaveNoDivergence() {
        ByteBuffer device = surface(new int[]{10, 20, 30, 255});
        ByteBuffer capture = surface(new int[]{10, 20, 30, 255});
        AtlasEstablishmentReadback.CellComparison comparison =
                AtlasEstablishmentReadback.compareCells(device, 64, 64, capture, RECTS, 64, 64);
        assertEquals(2, comparison.rects, "only the two in-bounds sprite rectangles are evaluated");
        assertEquals(0, comparison.diverged);
        assertEquals(0, comparison.devPatterns);
        assertEquals(0, comparison.capPatterns);
        assertTrue(comparison.flagged.isEmpty());
    }

    @Test
    void oneChangedCellIsFlaggedWithItsCellCoordinates() {
        ByteBuffer device = surface(new int[]{10, 20, 30, 255});
        ByteBuffer capture = surface(new int[]{10, 20, 30, 255});
        fillCell(device, 1, 0, i -> new int[]{99, 20, 30, 255});
        AtlasEstablishmentReadback.CellComparison comparison =
                AtlasEstablishmentReadback.compareCells(device, 64, 64, capture, RECTS, 64, 64);
        assertEquals(1, comparison.diverged);
        assertEquals(1, comparison.flagged.size());
        AtlasEstablishmentReadback.CellLine cell = comparison.flagged.get(0);
        assertEquals(2, cell.index);
        assertEquals(1, cell.cellU);
        assertEquals(0, cell.cellV);
        assertFalse(cell.match);
        assertFalse(cell.devPattern);
    }

    @Test
    void missingPatternOnTheDeviceSideIsFlaggedEvenThoughItAlsoDiverges() {
        ByteBuffer device = surface(new int[]{10, 20, 30, 255});
        ByteBuffer capture = surface(new int[]{10, 20, 30, 255});
        fillCell(device, 0, 0, i -> (i % 2 == 0)
                ? new int[]{0, 0, 0, 255} : new int[]{255, 0, 255, 255});
        AtlasEstablishmentReadback.CellComparison comparison =
                AtlasEstablishmentReadback.compareCells(device, 64, 64, capture, RECTS, 64, 64);
        assertEquals(1, comparison.devPatterns);
        assertEquals(0, comparison.capPatterns);
        assertEquals(1, comparison.flagged.size());
        assertTrue(comparison.flagged.get(0).devPattern);
        assertEquals(1, comparison.flagged.get(0).index);
    }

    @Test
    void missingPatternOnTheCaptureSideOnlyIsCountedAsCapturePattern() {
        ByteBuffer device = surface(new int[]{10, 20, 30, 255});
        ByteBuffer capture = surface(new int[]{10, 20, 30, 255});
        fillCell(capture, 0, 0, i -> (i % 2 == 0)
                ? new int[]{0, 0, 0, 255} : new int[]{255, 0, 255, 255});
        AtlasEstablishmentReadback.CellComparison comparison =
                AtlasEstablishmentReadback.compareCells(device, 64, 64, capture, RECTS, 64, 64);
        assertEquals(0, comparison.devPatterns);
        assertEquals(1, comparison.capPatterns);
        assertEquals(1, comparison.diverged, "a capture-side pattern still diverges from the device content");
    }
}
