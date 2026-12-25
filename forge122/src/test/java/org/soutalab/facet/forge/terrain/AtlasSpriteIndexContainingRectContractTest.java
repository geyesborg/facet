package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link AtlasSpriteIndex#spriteContainingRect} must refuse a NaN or
 * inverted query rectangle instead of naming a sprite: every containment
 * comparison is false for NaN, so an unguarded scan read a quad carrying
 * NaN UVs as fitting the smallest registered sprite, and the face table's
 * defensive correction re-based it onto that sprite rather than leaving
 * it uncorrected. An inverted rectangle (min past max on either axis) is
 * likewise contained by nothing, however wide the sprite.
 */
class AtlasSpriteIndexContainingRectContractTest {

    /** A sprite with a fixed atlas rectangle. */
    private static TextureAtlasSprite sprite(String name, float minU, float minV,
                                             float maxU, float maxV) {
        return new TextureAtlasSprite(name) {
            @Override
            public float getMinU() {
                return minU;
            }

            @Override
            public float getMinV() {
                return minV;
            }

            @Override
            public float getMaxU() {
                return maxU;
            }

            @Override
            public float getMaxV() {
                return maxV;
            }
        };
    }

    private static AtlasSpriteIndex indexWith(TextureAtlasSprite... sprites) {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 1024);
        for (TextureAtlasSprite sprite : sprites) {
            index.indexFor(sprite);
        }
        return index;
    }

    @Test
    void nanQueryRectangleIsContainedByNothing() {
        TextureAtlasSprite small = sprite("test:small", 0.0f, 0.0f, 0.25f, 0.25f);
        TextureAtlasSprite large = sprite("test:large", 0.0f, 0.0f, 1.0f, 1.0f);
        AtlasSpriteIndex index = indexWith(large, small);
        float nan = Float.NaN;
        assertNull(index.spriteContainingRect(nan, 0.1f, 0.2f, 0.2f));
        assertNull(index.spriteContainingRect(0.1f, nan, 0.2f, 0.2f));
        assertNull(index.spriteContainingRect(0.1f, 0.1f, nan, 0.2f));
        assertNull(index.spriteContainingRect(0.1f, 0.1f, 0.2f, nan));
        assertNull(index.spriteContaining(nan, 0.1f));
        assertNull(index.spriteContaining(0.1f, nan));
    }

    @Test
    void invertedQueryRectangleIsContainedByNothing() {
        TextureAtlasSprite large = sprite("test:large", 0.0f, 0.0f, 1.0f, 1.0f);
        AtlasSpriteIndex index = indexWith(large);
        assertNull(index.spriteContainingRect(0.9f, 0.1f, 0.1f, 0.2f));
        assertNull(index.spriteContainingRect(0.1f, 0.9f, 0.2f, 0.1f));
    }

    @Test
    void finiteQueryStillResolvesToTheSmallestContainingSprite() {
        TextureAtlasSprite small = sprite("test:small", 0.0f, 0.0f, 0.25f, 0.25f);
        TextureAtlasSprite large = sprite("test:large", 0.0f, 0.0f, 1.0f, 1.0f);
        AtlasSpriteIndex index = indexWith(large, small);
        assertSame(small, index.spriteContainingRect(0.1f, 0.1f, 0.2f, 0.2f));
        assertSame(large, index.spriteContainingRect(0.1f, 0.1f, 0.5f, 0.2f));
        assertSame(small, index.spriteContaining(0.1f, 0.1f));
        assertNull(index.spriteContainingRect(1.1f, 0.1f, 1.2f, 0.2f));
        // A degenerate point rectangle on the boundary still counts as contained.
        assertSame(small, index.spriteContainingRect(0.25f, 0.25f, 0.25f, 0.25f));
    }

    @Test
    void spriteWithNanBoundsContainsNothing() {
        TextureAtlasSprite broken = sprite("test:broken", Float.NaN, 0.0f, 0.25f, 0.25f);
        AtlasSpriteIndex index = indexWith(broken);
        assertNull(index.spriteContainingRect(0.1f, 0.1f, 0.2f, 0.2f));
        assertNull(index.spriteContaining(0.1f, 0.1f));
    }
}
