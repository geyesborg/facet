package org.soutalab.celtium.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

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
        assertSame(elsewhere, index.spriteAtCell(7 | (3 << 8)));
        assertEquals(1, index.spritesAtCell(7 | (3 << 8)));
        assertNull(index.spriteAtCell(9 | (9 << 8)));
        assertEquals(0, index.spritesAtCell(9 | (9 << 8)));
    }
}
