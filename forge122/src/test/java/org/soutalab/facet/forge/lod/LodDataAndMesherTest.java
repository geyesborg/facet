package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodDataAndMesherTest {

    @Test
    void columnarSpanPacksAndDownsamplesPreservingWaterAndLights() {
        long[] c0 = {
                ColumnarSpan.pack(0, 50, 1, ColumnarSpan.TINT_WHITE_RGB15, 0, 2, 0),
                ColumnarSpan.pack(51, 62, 2, ColumnarSpan.TINT_WHITE_RGB15, 14, 0,
                        ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT)
        };
        long[] c1 = {
                ColumnarSpan.pack(0, 50, 1, ColumnarSpan.TINT_WHITE_RGB15, 0, 12, 0),
                ColumnarSpan.pack(51, 62, 2, ColumnarSpan.TINT_WHITE_RGB15, 15, 0,
                        ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT)
        };
        long[] c2 = {
                ColumnarSpan.pack(0, 50, 3, ColumnarSpan.TINT_WHITE_RGB15, 0, 0, 0)
        };
        long[] c3 = new long[0];

        ColumnarSpan.DownsampleScratch scratch = new ColumnarSpan.DownsampleScratch();
        long[] out = new long[16];
        int n = ColumnarSpan.downsample2x2(
                c0, 0, c0.length,
                c1, 0, c1.length,
                c2, 0, c2.length,
                c3, 0, c3.length,
                1, scratch, out, 0);

        assertEquals(2, n);
        // Floor [0..50]: mode material is 1 (2 votes vs 1 vote for 3), max blockLight is 12
        assertEquals(0, ColumnarSpan.yMin(out[0]));
        assertEquals(50, ColumnarSpan.yMax(out[0]));
        assertEquals(1, ColumnarSpan.materialId(out[0]));
        assertEquals(12, ColumnarSpan.blockLight(out[0]));

        // Water [51..62]: preserved as independent water span with max skyLight 15
        assertEquals(51, ColumnarSpan.yMin(out[1]));
        assertEquals(62, ColumnarSpan.yMax(out[1]));
        assertEquals(2, ColumnarSpan.materialId(out[1]));
        assertTrue(ColumnarSpan.isWater(out[1]));
        assertEquals(15, ColumnarSpan.skyLight(out[1]));
    }

    @Test
    void mesherGreedyMergesFlatSurfaceAndSeparatesWaterWithDepthAbsorption() {
        LodPalette palette = new LodPalette();
        int stoneId = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int waterId = palette.registerSynthetic(0x2F66B8, 46,
                ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT, LodQuad.MATERIAL_WATER, false);

        int w = 32;
        int h = 64;
        int[] mats = new int[w * h * w];
        // Fill flat stone floor at y=0..49 and water on half the tile at y=50..61
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < 50; y++) {
                    mats[(y * w + z) * w + x] = stoneId;
                }
                if (x < 16) {
                    for (int y = 50; y < 62; y++) {
                        mats[(y * w + z) * w + x] = waterId;
                    }
                }
            }
        }

        ColumnarSpan.ColumnGrid grid = LodColumnIngester.ingestDenseGrid(w, h, mats, null, null, null, palette);
        LodTileMesher.Scratch scratch = new LodTileMesher.Scratch();
        LodTileMesher.MeshedTile meshed = LodTileMesher.mesh(grid, palette, scratch);

        assertEquals(0, meshed.minY());
        assertEquals(61, meshed.maxY());
        assertTrue(meshed.opaqueQuadCount() > 0);
        // Greedy merge over 16x32 water top bounded by 8x8 sub-chunks => exactly 2 * 4 = 8 water quads!
        assertEquals(8, meshed.translucentQuadCount());

        // Verify water quad has depth absorption applied (darker R than base 0x2F=47 and alpha6 > 46)
        LodQuad firstWater = new LodQuad(
                meshed.translucentWords()[0],
                meshed.translucentWords()[1],
                meshed.translucentWords()[2]);
        assertTrue(firstWater.isWater());
        assertEquals(8, firstWater.extU());
        assertEquals(8, firstWater.extV());
        assertTrue(firstWater.colorR() < 47);
        assertTrue(firstWater.alpha6() > 46);
    }

    @Test
    void mesherLightsSideFacesByNeighbourCellNotSpanInterior() {
        // Item 3 black wedge/slab: span light is the interior light of an opaque column
        // (sky 0 below the surface cell), so side faces baked with it were pure black on
        // every cliff and tile-edge wall. A face must take the light of the cell it
        // points into: sky-open neighbour -> 15, enclosed cave neighbour -> span light.
        LodPalette palette = new LodPalette();
        int stoneId = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);

        int w = 32;
        int h = 64;
        int[] mats = new int[w * h * w];
        int[] sky = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                int top = x < 16 ? 63 : 59;
                for (int y = 0; y <= top; y++) {
                    int idx = (y * w + z) * w + x;
                    mats[idx] = stoneId;
                    sky[idx] = y == top ? 15 : 0;
                }
            }
        }
        // Enclosed cave pocket inside the high side.
        mats[(30 * w + 16) * w + 8] = 0;

        ColumnarSpan.ColumnGrid grid = LodColumnIngester.ingestDenseGrid(w, h, mats, sky, null, null, palette);
        LodTileMesher.MeshedTile meshed = LodTileMesher.mesh(grid, palette, new LodTileMesher.Scratch());

        boolean cliffLit = false;
        boolean caveDark = false;
        boolean topLit = false;
        for (int i = 0; i < meshed.opaqueQuadCount(); i++) {
            LodQuad q = new LodQuad(meshed.opaqueWords()[i * 3],
                    meshed.opaqueWords()[i * 3 + 1], meshed.opaqueWords()[i * 3 + 2]);
            if (q.axis() == LodQuad.AXIS_X && q.x() == 15 && !q.negFace() && q.y() >= 60) {
                // Cliff face above the low side: neighbouring cell is open to the sky.
                assertEquals(15, q.skyLight(), "cliff side face must be sky-lit");
                cliffLit = true;
            }
            if (q.axis() == LodQuad.AXIS_X && q.x() == 0 && q.negFace()) {
                // Tile-boundary wall: no neighbouring column in the grid, sky-open.
                assertEquals(15, q.skyLight(), "tile-edge wall must be sky-lit");
            }
            if (q.axis() == LodQuad.AXIS_X && q.x() == 7 && !q.negFace() && q.y() == 30) {
                // Cave pocket wall under an opaque neighbour top: legitimate darkness.
                assertEquals(0, q.skyLight(), "enclosed cave face keeps span light");
                caveDark = true;
            }
            if (q.axis() == LodQuad.AXIS_Y && !q.negFace() && q.y() == 63) {
                assertEquals(15, q.skyLight(), "top face keeps span light");
                topLit = true;
            }
        }
        assertTrue(cliffLit, "cliff side faces present");
        assertTrue(caveDark, "cave pocket side face present");
        assertTrue(topLit, "top faces present");
    }

    @Test
    void mesherLightsEnclosedPocketAndUndersideFaces() {
        // Item 3 black residual after the first side-face fix (near-black 0.022 vs
        // light-forced-white 0.004): enclosed pocket faces (under canopy, overhang
        // notch) and overhang undersides kept span sky 0. They must take propagated
        // sky approximations, while deep cave walls/ceilings stay dark.
        LodPalette palette = new LodPalette();
        int stoneId = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int leafId = palette.registerSynthetic(0x2E7D32, LodQuad.MAX_ALPHA_6,
                ColumnarSpan.FLAG_LEAF, LodQuad.MATERIAL_SAND_STONE, false);

        int w = 32;
        int h = 64;
        int[] mats = new int[w * h * w];
        int[] sky = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                int top = 40;
                if (x >= 20 && x <= 23) top = 50;      // cliff block for the overhang notch
                if (x >= 24) top = 60;                  // solid block for the deep cave
                if (x >= 4 && x <= 7 && z >= 4 && z <= 11) top = 44; // step under canopy
                for (int y = 0; y <= top; y++) {
                    int idx = (y * w + z) * w + x;
                    mats[idx] = stoneId;
                    sky[idx] = y == top ? 15 : 0;
                }
                if (x >= 4 && x <= 11 && z >= 4 && z <= 11) {
                    for (int y = 48; y <= 50; y++) {    // leaf canopy, 3 layers
                        int idx = (y * w + z) * w + x;
                        mats[idx] = leafId;
                        sky[idx] = 15;
                    }
                }
                if (x >= 4 && x <= 11 && z >= 20 && z <= 27) {
                    for (int y = 50; y <= 52; y++) {    // floating slab (overhang underside)
                        int idx = (y * w + z) * w + x;
                        mats[idx] = stoneId;
                        sky[idx] = y == 52 ? 15 : 0;
                    }
                }
            }
        }
        // Overhang notch carved into the cliff base at x=20, y=41..44, z=16.
        for (int y = 41; y <= 44; y++) {
            mats[(y * w + 16) * w + 20] = 0;
        }
        // Deep cave pocket inside the solid block.
        mats[(30 * w + 16) * w + 27] = 0;

        ColumnarSpan.ColumnGrid grid = LodColumnIngester.ingestDenseGrid(w, h, mats, sky, null, null, palette);
        LodTileMesher.MeshedTile meshed = LodTileMesher.mesh(grid, palette, new LodTileMesher.Scratch());

        boolean canopyStepLit = false;
        boolean notchLit = false;
        boolean caveWallDark = false;
        boolean caveCeilingDark = false;
        boolean slabEdgeUndersideLit = false;
        boolean slabInnerUndersideDark = false;
        for (int i = 0; i < meshed.opaqueQuadCount(); i++) {
            LodQuad q = new LodQuad(meshed.opaqueWords()[i * 3],
                    meshed.opaqueWords()[i * 3 + 1], meshed.opaqueWords()[i * 3 + 2]);
            if (q.axis() == LodQuad.AXIS_X && q.x() == 7 && !q.negFace() && q.y() == 41 && q.z() == 5) {
                // Step face under 3-layer canopy (canopy-interior row; the z=4 edge row
                // takes 14 from the sky-open column beside the canopy): leaf cover
                // attenuates 15 -> 12.
                assertEquals(12, q.skyLight(), "under-canopy pocket face takes leaf-attenuated sky");
                canopyStepLit = true;
            }
            if (q.axis() == LodQuad.AXIS_X && q.x() == 21 && q.negFace() && q.y() == 41 && q.z() == 16) {
                // Notch wall: sky-open column one step from the pocket -> 14.
                assertEquals(14, q.skyLight(), "overhang notch face takes propagated sky");
                notchLit = true;
            }
            if (q.axis() == LodQuad.AXIS_X && q.x() == 26 && !q.negFace() && q.y() == 30 && q.z() == 16) {
                assertEquals(0, q.skyLight(), "deep cave wall keeps span light");
                caveWallDark = true;
            }
            if (q.axis() == LodQuad.AXIS_Y && q.negFace() && q.x() == 27 && q.y() == 31 && q.z() == 16) {
                assertEquals(0, q.skyLight(), "cave ceiling keeps span light");
                caveCeilingDark = true;
            }
            if (q.axis() == LodQuad.AXIS_Y && q.negFace() && q.y() == 50 && q.z() == 24 && q.x() == 4) {
                assertEquals(12, q.skyLight(), "overhang underside edge takes propagated sky");
                slabEdgeUndersideLit = true;
            }
            if (q.axis() == LodQuad.AXIS_Y && q.negFace() && q.y() == 50 && q.z() == 24 && q.x() == 8) {
                assertEquals(0, q.skyLight(), "slab interior underside has no sky-open neighbour");
                slabInnerUndersideDark = true;
            }
        }
        assertTrue(canopyStepLit, "under-canopy step face present");
        assertTrue(notchLit, "overhang notch face present");
        assertTrue(caveWallDark, "deep cave wall present");
        assertTrue(caveCeilingDark, "cave ceiling present");
        assertTrue(slabEdgeUndersideLit, "slab edge underside present");
        assertTrue(slabInnerUndersideDark, "slab interior underside present");
    }
}
