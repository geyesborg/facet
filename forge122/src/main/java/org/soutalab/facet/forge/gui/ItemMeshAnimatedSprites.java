package org.soutalab.facet.forge.gui;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import org.soutalab.facet.impl.render.terrain.sprite.SpriteUtil;

/**
 * The animated sprites an item mesh cache plan must keep ticking (issue #3313).
 * <p>
 * The mesh cache replays stored vertex bytes on a hit and never reaches
 * {@code RenderItem.renderQuads}, which is the only per-draw path that marks a
 * sprite active for the {@code animateOnlyVisibleTextures} gate. A plan
 * therefore remembers the distinct animated sprites of the model it was built
 * from and marks them active on every replay, exactly as
 * {@link GuiItemBakeController} does on a bake-cache hit. Static models collect
 * the shared empty array and pay nothing on replay.
 */
public final class ItemMeshAnimatedSprites {
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final TextureAtlasSprite[] NONE = new TextureAtlasSprite[0];

    private ItemMeshAnimatedSprites() {
    }

    /**
     * Collects the distinct animated sprites across all seven quad lists (six
     * faces plus the null face) — the same lists the plan is built from. A quad
     * whose sprite query throws is skipped: it cannot be marked, and one bad
     * quad must not take the whole item draw down with it.
     */
    public static TextureAtlasSprite[] collect(IBakedModel model) {
        List<TextureAtlasSprite> animated = null;
        for (int i = 0; i < 7; i++) {
            List<BakedQuad> quads = model.getQuads((IBlockState) null,
                    i < FACINGS.length ? FACINGS[i] : null, 0L);
            if (quads == null || quads.isEmpty()) {
                continue;
            }
            for (BakedQuad quad : quads) {
                if (quad == null) {
                    continue;
                }
                TextureAtlasSprite sprite;
                try {
                    sprite = quad.getSprite();
                    if (sprite == null || !sprite.hasAnimationMetadata()) {
                        continue;
                    }
                } catch (RuntimeException error) {
                    continue;
                }
                if (animated == null) {
                    animated = new ArrayList<>(2);
                }
                boolean seen = false;
                for (TextureAtlasSprite known : animated) {
                    if (known == sprite) {
                        seen = true;
                        break;
                    }
                }
                if (!seen) {
                    animated.add(sprite);
                }
            }
        }
        return animated == null ? NONE : animated.toArray(new TextureAtlasSprite[0]);
    }

    /** Marks every collected sprite active for the visible-only animation gate. */
    public static void markActive(TextureAtlasSprite[] animatedSprites) {
        for (TextureAtlasSprite sprite : animatedSprites) {
            SpriteUtil.markSpriteActive(sprite);
        }
    }
}
