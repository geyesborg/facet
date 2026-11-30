package org.soutalab.facet.forge.util;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The stitch-time UV index link of the face-table correction's atlas-wide
 * second chance (IE belt, 2026-12-01): the quad tree is built exactly as
 * {@code TextureAtlasMixin.generateQuadTree} builds it - over every uploaded
 * sprite, keyed by the sprite's frame rectangle (origin, icon size) - and is
 * queried with the same rounding {@code celeritas$findFromUV} applies. The
 * belt acceptance leg showed the fallback never firing in a real run; this
 * pins the tree half of the chain in isolation, so the leg's rescue census
 * only has to separate the game-side links (tree built at all, candidate
 * gate) from this one.
 */
class QuadTreeFindFromUvTest {

    private static final int ATLAS = 1024;

    /** A sprite of the given pixel size at the given pixel origin of the atlas. */
    private static TextureAtlasSprite sprite(String name, int originX, int originY,
                                             int width, int height) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(name) {
        };
        sprite.setIconWidth(width);
        sprite.setIconHeight(height);
        sprite.initSprite(ATLAS, ATLAS, originX, originY, false);
        return sprite;
    }

    /** The tree as the mixin builds it at stitch time. */
    private static QuadTree<TextureAtlasSprite> treeOf(List<TextureAtlasSprite> sprites) {
        int minSize = sprites.stream()
                .mapToInt(sprite -> Math.max(sprite.getIconWidth(), sprite.getIconHeight()))
                .min().getAsInt();
        return new QuadTree<>(new Rect2i(0, 0, ATLAS, ATLAS), minSize, sprites,
                sprite -> new Rect2i(sprite.getOriginX(), sprite.getOriginY(),
                        sprite.getIconWidth(), sprite.getIconHeight()));
    }

    /** The mixin's query: UV to atlas pixel by rounding, then the tree walk. */
    private static TextureAtlasSprite findFromUv(QuadTree<TextureAtlasSprite> tree,
                                                 float u, float v) {
        int x = Math.round(u * ATLAS);
        int y = Math.round(v * ATLAS);
        return tree.find(x, y);
    }

    @Test
    void theBeltSpriteIsFoundAtItsFrameCentroid() {
        TextureAtlasSprite belt = sprite("immersiveengineering:blocks/conveyor", 256, 512, 16, 16);
        TextureAtlasSprite neighbour = sprite("immersiveengineering:blocks/metal", 272, 512, 16, 16);
        TextureAtlasSprite big = sprite("minecraft:blocks/planks", 0, 0, 64, 64);
        QuadTree<TextureAtlasSprite> tree = treeOf(List.of(belt, neighbour, big));
        // The centre of the belt sprite's frame: (264, 520) of 1024.
        assertSame(belt, findFromUv(tree, 264.0f / ATLAS, 520.0f / ATLAS));
        assertSame(neighbour, findFromUv(tree, 280.0f / ATLAS, 520.0f / ATLAS));
        assertSame(big, findFromUv(tree, 32.0f / ATLAS, 32.0f / ATLAS));
    }

    @Test
    void aPointBelowTheFirstFrameDoesNotReturnTheBeltSprite() {
        TextureAtlasSprite belt = sprite("immersiveengineering:blocks/conveyor", 256, 512, 16, 16);
        QuadTree<TextureAtlasSprite> tree = treeOf(List.of(belt));
        // Frame three of the belt's 16x256 allocation strip - (264, 568) - is
        // outside the frame rectangle the tree keys on, and nothing else is
        // uploaded there.
        assertNull(findFromUv(tree, 264.0f / ATLAS, 568.0f / ATLAS));
        // Empty atlas space resolves to no candidate as well.
        assertNull(findFromUv(tree, 900.0f / ATLAS, 100.0f / ATLAS));
    }
}
