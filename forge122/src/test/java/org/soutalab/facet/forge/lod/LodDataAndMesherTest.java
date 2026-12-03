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
}
