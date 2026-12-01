package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The R-125 additions to {@link AtlasSpriteIndex}: a non-registering index lookup (the
 * face-table census must not perturb first-seen order by asking), the sprite-at-index
 * and name snapshots, and the cell-occupant readings that name what a fallback quad
 * sampling cell (0, 0) would actually show.
 */
class AtlasSpriteIndexTest {

    /** A sprite with a fixed UV origin; the atlas is 1024px, so cells are 64 across. */
    private static TextureAtlasSprite sprite(String name, float minU, float minV) {
        return new TextureAtlasSprite(name) {
            @Override
            public float getMinU() {
                return minU;
            }

            @Override
            public float getMinV() {
                return minV;
            }
        };
    }

    @Test
    void indexOfDoesNotRegister() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        TextureAtlasSprite unseen = sprite("minecraft:blocks/unseen", 0.0f, 0.0f);
        assertEquals(-1, index.indexOf(unseen));
        assertEquals(0, index.size(), "asking must not hand out an index");
        TextureAtlasSprite seen = sprite("minecraft:blocks/seen", 0.25f, 0.0f);
        int assigned = index.indexFor(seen);
        assertEquals(assigned, index.indexOf(seen));
        assertSame(seen, index.spriteAt(assigned));
        assertNull(index.spriteAt(assigned + 100));
    }

    @Test
    void spriteNamesFollowTheIndex() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        index.indexFor(sprite("minecraft:blocks/a", 0.0f, 0.0f));
        index.indexFor(sprite("minecraft:blocks/b", 0.25f, 0.0f));
        String[] names = index.spriteNames();
        assertEquals(3, names.length);
        assertNull(names[0], "entry 0 is the unknown sprite");
        assertEquals("minecraft:blocks/a", names[1]);
        assertEquals("minecraft:blocks/b", names[2]);
    }

    /**
     * The BH14-1 grid bound: {@code cellOutOfGrid} judges the sprite's ORIGIN cell -
     * the only value the packed axis form carries - against the 256x256 grid. The
     * atlas here is 8192px (512 cells across), the shape a large modpack atlas takes.
     * A sprite whose origin sits at cell 255 stays on the axis path even though a
     * multi-cell sprite starting there spans past cell 256: both axis consumers
     * sample from the origin in float (the built-in form tiles within the origin
     * cell via fract, the pack form adds the quad's block extents unmasked), so the
     * span never wraps - only the origin can.
     */
    @Test
    void cellOutOfGridJudgesTheOriginCell() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(8192, 8192);
        // Fully in-grid.
        assertFalse(index.cellOutOfGrid(sprite("minecraft:blocks/in", 48f / 8192f, 80f / 8192f)));
        // Origin exactly at the last representable cell, 255, on either axis.
        assertFalse(index.cellOutOfGrid(sprite("minecraft:blocks/edge-u", 4080f / 8192f, 0.0f)));
        assertFalse(index.cellOutOfGrid(sprite("minecraft:blocks/edge-v", 0.0f, 4080f / 8192f)));
        // Origin at the first unrepresentable cell, 256: cellFor would wrap it to 0.
        assertTrue(index.cellOutOfGrid(sprite("minecraft:blocks/wrap-u", 4096f / 8192f, 0.0f)));
        assertTrue(index.cellOutOfGrid(sprite("minecraft:blocks/wrap-v", 0.0f, 4096f / 8192f)));
        // Fully out of grid on both axes.
        assertTrue(index.cellOutOfGrid(sprite("minecraft:blocks/out", 4800f / 8192f, 6400f / 8192f)));
    }

    @Test
    void cellOutOfGridIsFalseWhenNothingCanWrap() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        // No atlas size set: cellFor returns 0 for every sprite, so nothing wraps.
        assertFalse(index.cellOutOfGrid(sprite("minecraft:blocks/any", 0.75f, 0.75f)));
        index.setAtlasSize(8192, 8192);
        assertFalse(index.cellOutOfGrid(null));
    }

    @Test
    void rectangularAtlasKeepsWideAndTallCellsDistinctFromLowByteAliases() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(8192, 16384);
        TextureAtlasSprite low = sprite("test:low", 3 * 16f / 8192, 7 * 16f / 16384);
        TextureAtlasSprite high = sprite("test:high", 259 * 16f / 8192, 775 * 16f / 16384);
        int lowIndex = index.indexFor(low);
        int highIndex = index.indexFor(high);

        int[] cells = index.cellTable();
        assertEquals(PackedAxisQuad.packCell(3, 7), cells[lowIndex]);
        assertEquals(PackedAxisQuad.packCell(259, 775), cells[highIndex]);
        assertSame(high, index.spriteAtCell(cells[highIndex]));
        assertEquals(16f / 8192, index.rectTable()[2]);
        assertEquals(16f / 16384, index.rectTable()[3]);
    }

    @Test
    void spriteAtCellNamesTheOccupantAndCountsSharers() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        TextureAtlasSprite origin = sprite("minecraft:blocks/origin", 0.0f, 0.0f);
        // A second sprite whose origin rounds into the same (0,0) cell (4px into it).
        TextureAtlasSprite sharer = sprite("minecraft:blocks/sharer", 4.0f / 1024.0f, 0.0f);
        // Cell (7,3): origin at 7*16px, 3*16px.
        TextureAtlasSprite elsewhere = sprite("minecraft:blocks/elsewhere",
                112.0f / 1024.0f, 48.0f / 1024.0f);
        index.indexFor(origin);
        index.indexFor(sharer);
        index.indexFor(elsewhere);
        assertSame(origin, index.spriteAtCell(0));
        assertEquals(2, index.spritesAtCell(0));
        assertSame(elsewhere, index.spriteAtCell(PackedAxisQuad.packCell(7, 3)));
        assertEquals(1, index.spritesAtCell(PackedAxisQuad.packCell(7, 3)));
        assertNull(index.spriteAtCell(PackedAxisQuad.packCell(9, 9)));
        assertEquals(0, index.spritesAtCell(PackedAxisQuad.packCell(9, 9)));
    }
}
