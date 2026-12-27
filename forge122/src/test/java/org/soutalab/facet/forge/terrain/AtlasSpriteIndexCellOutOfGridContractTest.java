package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code cellOutOfGrid} is the guard that keeps a sprite whose origin cell
 * the packed axis form cannot represent from reaching {@code cellFor}
 * (whose {@code packCell} refuses it). The grid starts at cell 0, so a
 * negative origin cell is out of grid exactly as one past the mask is,
 * and a NaN origin must not round to cell (0, 0) and pass as that sprite.
 */
class AtlasSpriteIndexCellOutOfGridContractTest {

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
    void negativeOriginCellIsOutOfGrid() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        // One whole cell left of / above the atlas: cell -1 on that axis.
        assertTrue(index.cellOutOfGrid(sprite("test:neg-u", -16f / 1024f, 0.0f)));
        assertTrue(index.cellOutOfGrid(sprite("test:neg-v", 0.0f, -16f / 1024f)));
        assertTrue(index.cellOutOfGrid(sprite("test:neg-both", -16f / 1024f, -16f / 1024f)));
    }

    @Test
    void nonFiniteOriginIsOutOfGrid() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        assertTrue(index.cellOutOfGrid(sprite("test:nan-u", Float.NaN, 0.0f)));
        assertTrue(index.cellOutOfGrid(sprite("test:nan-v", 0.0f, Float.NaN)));
        assertTrue(index.cellOutOfGrid(sprite("test:inf-u", Float.POSITIVE_INFINITY, 0.0f)));
        assertTrue(index.cellOutOfGrid(sprite("test:neg-inf-v", 0.0f, Float.NEGATIVE_INFINITY)));
    }

    @Test
    void inGridOriginsStayInGrid() {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        assertFalse(index.cellOutOfGrid(sprite("test:origin", 0.0f, 0.0f)));
        assertFalse(index.cellOutOfGrid(sprite("test:in", 48f / 1024f, 80f / 1024f)));
        // A sub-half-cell negative origin still rounds into cell 0, the
        // same rounding cellFor applies, so it stays representable.
        assertFalse(index.cellOutOfGrid(sprite("test:slightly-neg", -4f / 1024f, 0.0f)));
        // No atlas size / no sprite: nothing can wrap, as before.
        AtlasSpriteIndex unsized = new AtlasSpriteIndex();
        assertFalse(unsized.cellOutOfGrid(sprite("test:unsized", -16f / 1024f, Float.NaN)));
        assertFalse(index.cellOutOfGrid(null));
    }
}
