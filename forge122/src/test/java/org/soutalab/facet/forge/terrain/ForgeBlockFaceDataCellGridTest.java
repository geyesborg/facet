package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The BH14-1 routing pin: the fillRow axis gate ({@link ForgeBlockFaceData#faceRoutesToAxisInGrid})
 * turns a canonical full-sprite face away from the packed axis path when its sprite's
 * cell origin lies outside the packed form's cell grid - {@code cellFor} cannot
 * represent such an origin in its per-component cell field. (Re-pinned at the BH14
 * landing: the bound follows PackedAxisQuad.CELL_MASK, 4096 cells on the current
 * CELL_BITS=12 form; BH14-1 was written against the 8-bit form's 256 grid.) The
 * escaped face falls into the general pool by the gate's false (fillRow's else
 * branch is the escape), and only these grid escapes are counted by
 * FACET_AXIS_CELL_ESCAPE_CENSUS: faces the plain section 5.3 gate rejects (partial
 * rectangles, multi-quad faces) are ordinary routing and must not inflate the
 * count. In-grid routing cases use an 8192px atlas (512 cells across), the shape a
 * large modpack atlas takes; the escape cases need an axis past 4096 cells, so
 * they use a 131072px atlas. Sprites are 16x16 at the origins under test.
 */
class ForgeBlockFaceDataCellGridTest {

    /** FaceBakery's per-facing corner positions (x, y, z per corner, vertex order). */
    private static final float[][][] FACE_CORNERS = {
            {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}}, // DOWN
            {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, // UP
            {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}}, // NORTH
            {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}}, // SOUTH
            {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}}, // WEST
            {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}, // EAST
    };

    /** The shrunk full-sprite locals in FaceBakery vertex order, as in the canonical-UV test. */
    private static final float[][] FULL_LOCALS = {
            {0.001f, 0.001f}, {0.001f, 0.999f}, {0.999f, 0.999f}, {0.999f, 0.001f}};

    /** A 16x16 sprite whose origin is atlas pixel ({@code originX}, {@code originY}) of an 8192x8192 atlas. */
    private static TextureAtlasSprite spriteAt(int originX, int originY) {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/cell_" + originX + "_" + originY) {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(8192, 8192, originX, originY, false);
        return sprite;
    }

    private static AtlasSpriteIndex index8192() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(8192, 8192);
        return index;
    }

    /** A 16x16 sprite whose origin is atlas pixel ({@code originX}, {@code originY}) of a 131072x131072 atlas. */
    private static TextureAtlasSprite spriteAtHuge(int originX, int originY) {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/cellh_" + originX + "_" + originY) {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(131072, 131072, originX, originY, false);
        return sprite;
    }

    private static AtlasSpriteIndex indexHuge() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(131072, 131072);
        return index;
    }

    /** Builds one quad in FaceBakery's ITEM-format layout, as in the canonical-UV test. */
    private static BakedQuad quad(TextureAtlasSprite sprite, int dir, float[][] locals) {
        int[] data = new int[28];
        float du = sprite.getMaxU() - sprite.getMinU();
        float dv = sprite.getMaxV() - sprite.getMinV();
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][0]);
            data[base + 1] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][1]);
            data[base + 2] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][2]);
            data[base + 3] = -1;
            data[base + 4] = Float.floatToRawIntBits(sprite.getMinU() + locals[c][0] * du);
            data[base + 5] = Float.floatToRawIntBits(sprite.getMinV() + locals[c][1] * dv);
        }
        return new BakedQuad(data, -1, EnumFacing.VALUES[dir], sprite, true,
                DefaultVertexFormats.ITEM);
    }

    @BeforeEach
    void resetCensus() {
        ForgeBlockFaceData.resetAxisCellEscapeCensus();
    }

    @Test
    void inGridCanonicalFaceStaysOnTheAxisPath() {
        AtlasSpriteIndex index = index8192();
        // Origin cell (16, 32): deep inside the grid.
        BakedQuad face = quad(spriteAt(256, 512), TerrainDirs.SOUTH, FULL_LOCALS);
        assertTrue(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(face), TerrainDirs.SOUTH, index));
        assertEquals(0, ForgeBlockFaceData.axisCellEscapeCensusSnapshot(),
                "an in-grid face is not an escape");
    }

    @Test
    void originAtLastRepresentableCellStaysOnTheAxisPath() {
        AtlasSpriteIndex index = indexHuge();
        // Origin cell 4095 is the last the packed form represents exactly.
        BakedQuad face = quad(spriteAtHuge(65520, 0), TerrainDirs.SOUTH, FULL_LOCALS);
        assertTrue(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(face), TerrainDirs.SOUTH, index));
        assertEquals(0, ForgeBlockFaceData.axisCellEscapeCensusSnapshot());
    }

    @Test
    void outOfGridCanonicalFaceEscapesAndIsCounted() {
        AtlasSpriteIndex index = indexHuge();
        // Origin cell 4096: the first the packed form cannot represent.
        BakedQuad face = quad(spriteAtHuge(65536, 0), TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(face), TerrainDirs.SOUTH, index),
                "a face whose sprite origin is unrepresentable must escape to the general pool");
        assertEquals(1, ForgeBlockFaceData.axisCellEscapeCensusSnapshot());
        // A second escaped face (origin cell (5000, 6000)) accumulates.
        BakedQuad further = quad(spriteAtHuge(80000, 96000), TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(further), TerrainDirs.SOUTH, index));
        assertEquals(2, ForgeBlockFaceData.axisCellEscapeCensusSnapshot());
    }

    @Test
    void ordinaryGeneralRoutingIsNotCountedAsAGridEscape() {
        AtlasSpriteIndex index = indexHuge();
        TextureAtlasSprite outSprite = spriteAtHuge(65536, 0);
        // A partial rectangle on an out-of-grid sprite: the plain gate rejects it
        // first, so the grid bound never sees it and the census stays silent.
        float[][] half = {
                {0.001f, 0.001f}, {0.001f, 0.999f}, {0.499f, 0.999f}, {0.499f, 0.001f}};
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(quad(outSprite, TerrainDirs.SOUTH, half)), TerrainDirs.SOUTH, index));
        // A two-quad face likewise escapes by the plain gate, uncounted.
        BakedQuad canonical = quad(outSprite, TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(canonical, canonical), TerrainDirs.SOUTH, index));
        assertEquals(0, ForgeBlockFaceData.axisCellEscapeCensusSnapshot(),
                "only faces the grid bound itself turns away are counted");
    }

    private static TextureAtlasSprite sizedSpriteAt(int originX, int originY, int width, int height) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(
                "biomesoplenty:blocks/sized_" + originX + "_" + originY + "_" + width + "x" + height) {
        };
        sprite.setIconWidth(width);
        sprite.setIconHeight(height);
        sprite.initSprite(8192, 8192, originX, originY, false);
        return sprite;
    }

    @Test
    void subCellAlignedOriginEscapesToGeneralAndIsCounted() {
        AtlasSpriteIndex index = index8192();
        // 16x16 sprite packed at an 8px-offset origin (half a 16px cell): cellFor
        // would round to the next cell and sample half of this sprite plus half of
        // the adjacent sprite ("half-and-half"). Must escape to the general pool.
        BakedQuad shiftedU = quad(sizedSpriteAt(264, 512, 16, 16), TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(shiftedU), TerrainDirs.SOUTH, index),
                "a 16x16 sprite with originX % 16 == 8 must escape to the general pool");
        BakedQuad shiftedV = quad(sizedSpriteAt(256, 520, 16, 16), TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(shiftedV), TerrainDirs.SOUTH, index),
                "a 16x16 sprite with originY % 16 == 8 must escape to the general pool");
        assertEquals(2, ForgeBlockFaceData.axisCellEscapeCensusSnapshot());
    }

    @Test
    void non16x16SpriteEscapesToGeneralAndIsCounted() {
        AtlasSpriteIndex index = index8192();
        // 32x32 sprite on a 16px-aligned origin: axis shaders hardcode 16px cells
        // and would crop it to its top-left 16x16 quadrant.
        BakedQuad hd32 = quad(sizedSpriteAt(256, 512, 32, 32), TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(hd32), TerrainDirs.SOUTH, index),
                "a 32x32 sprite must escape to the general pool");
        // 8x8 sprite on a 16px-aligned origin: axis shaders would bleed 8px into
        // neighbouring sprites (half-and-half).
        BakedQuad small8 = quad(sizedSpriteAt(256, 512, 8, 8), TerrainDirs.SOUTH, FULL_LOCALS);
        assertFalse(ForgeBlockFaceData.faceRoutesToAxisInGrid(
                List.of(small8), TerrainDirs.SOUTH, index),
                "an 8x8 sprite must escape to the general pool");
        assertEquals(2, ForgeBlockFaceData.axisCellEscapeCensusSnapshot());
    }
}
