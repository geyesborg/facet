package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

/**
 * The CTM mod samples a texture by fraction of its sprite, so a joined texture's base and sheet
 * may have any sizes. Facet builds its tiles at the larger of the two, enlarging the smaller
 * picture pixel for pixel.
 */
class CtmModTextureSizesContractTest {

    @Test
    void theUsualSixteenPixelTextureKeepsSixteenPixelTiles() {
        assertEquals(16, CtmAtlas.joinedTileSize(16, 16, 32, 32));
    }

    @Test
    void mixedSizesTakeTheLargerOne() {
        // Twilight Forest's castle door rune: a 32 base with a 32 sheet of 16-pixel quarters.
        assertEquals(32, CtmAtlas.joinedTileSize(32, 32, 32, 32));
        assertEquals(32, CtmAtlas.joinedTileSize(16, 16, 64, 64));
        assertEquals(32, CtmAtlas.joinedTileSize(32, 32, 16, 16));
    }

    @Test
    void aHighResolutionTextureKeepsItsResolution() {
        // Chisel's antiblock, and any HD resource pack: a 32 base with a 64 sheet.
        assertEquals(32, CtmAtlas.joinedTileSize(32, 32, 64, 64));
        assertEquals(64, CtmAtlas.joinedTileSize(64, 64, 128, 128));
    }

    @Test
    void sizesThatDoNotFitAreRefused() {
        assertEquals(0, CtmAtlas.joinedTileSize(16, 16, 48, 48), "24 is not a whole multiple of 16");
        assertEquals(0, CtmAtlas.joinedTileSize(16, 32, 32, 32), "base not square");
        assertEquals(0, CtmAtlas.joinedTileSize(16, 16, 32, 64), "sheet not square");
        assertEquals(0, CtmAtlas.joinedTileSize(16, 16, 33, 33), "odd sheet");
        assertEquals(0, CtmAtlas.joinedTileSize(0, 0, 32, 32));
    }

    @Test
    void enlargingRepeatsEachPixel() {
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
        int[] colours = {0xFF000001, 0xFF000002, 0xFF000003, 0xFF000004};
        image.setRGB(2, 2, 0xFF000001);
        image.setRGB(3, 2, 0xFF000002);
        image.setRGB(2, 3, 0xFF000003);
        image.setRGB(3, 3, 0xFF000004);
        int[] enlarged = CtmAtlas.enlargedCell(image, 2, 2, 2, 4);
        int[] expected = new int[16];
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                expected[row * 4 + column] = colours[(row / 2) * 2 + column / 2];
            }
        }
        assertArrayEquals(expected, enlarged);
        assertArrayEquals(new int[]{0xFF000001, 0xFF000002, 0xFF000003, 0xFF000004},
                CtmAtlas.enlargedCell(image, 2, 2, 2, 2), "the same size copies the cell");
    }

    @Test
    void edgesFullCellsThatEnlargeWholeFactorToTheBaseSizeFit() {
        assertTrue(CtmAtlas.cellEnlargesTo(16, 16), "a 64 sheet of 16-pixel cells on a 16 base");
        assertTrue(CtmAtlas.cellEnlargesTo(32, 32), "a 128 sheet of 32-pixel cells on a 32 base");
        assertTrue(CtmAtlas.cellEnlargesTo(8, 16), "a smaller cell enlarged up");
        assertTrue(CtmAtlas.cellEnlargesTo(16, 32));
    }

    @Test
    void edgesFullShapesThatDoNotFitAreRefused() {
        // Issue #5128: a 16 base with a 128 sheet has 32-pixel cells, and the
        // enlargement divided the size by the cell - a division by zero.
        assertFalse(CtmAtlas.cellEnlargesTo(32, 16), "cell larger than the base");
        // A 48 base with 32-pixel cells indexed past the cell instead.
        assertFalse(CtmAtlas.cellEnlargesTo(32, 48), "cell does not divide the base");
        // The whole-sheet slot enlarges the sheet itself as one cell.
        assertFalse(CtmAtlas.cellEnlargesTo(128, 16), "whole sheet larger than the base");
        assertFalse(CtmAtlas.cellEnlargesTo(0, 16));
        assertFalse(CtmAtlas.cellEnlargesTo(16, 0));
    }

    @Test
    void gridTexturesTakeTheirCellSizeFromThePicture() {
        assertEquals(16, CtmAtlas.gridCellSize(32, 32, 2, 2), "a 32-pixel ctmh");
        assertEquals(32, CtmAtlas.gridCellSize(64, 64, 2, 2), "a 64-pixel ctmh of an HD pack");
        assertEquals(16, CtmAtlas.gridCellSize(64, 32, 4, 2), "a 4 by 2 pattern");
        assertEquals(0, CtmAtlas.gridCellSize(64, 48, 2, 2), "cells not square");
        assertEquals(0, CtmAtlas.gridCellSize(30, 30, 2, 2), "not whole cells of an even size");
        assertEquals(0, CtmAtlas.gridCellSize(32, 32, 0, 2));
    }
}
