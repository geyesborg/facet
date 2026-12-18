package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.util.MipmapHelper;

/**
 * The block-entity sprites {@link StaticBeBaker} stitches into the block atlas are mipmapped
 * with it, so they take the same transparent-pixel colour rewrite as block textures. Without
 * it, filtering blends the colour stored in their fully transparent pixels - pure white in
 * the vanilla bed sprites - into the baked geometry's edges (issue #2035, the same seat as
 * the Chisel bookshelf stripes in #2031).
 */
class EntitySpriteMipColorsContractTest {

    @Test
    void everySpriteTheBakeRegistersTakesTheRewrite() {
        for (String name : StaticBeBaker.spriteNames()) {
            assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:" + name),
                    "baked entity sprite misses the rewrite: " + name);
        }
    }

    @Test
    void representativeBakedSpritesTakeTheRewrite() {
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/bed/white"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/chest/normal"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/shulker/shulker_purple"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/skeleton/skeleton"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/zombie/zombie"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/enderdragon/dragon"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:entity/steve"));
    }

    @Test
    void entityTexturesOutsideTheBakeKeepTheExclusion() {
        // Only the vanilla sprites the bake registers are admitted; other namespaces and
        // non-atlas entity textures keep the historical non-block exclusion.
        assertFalse(MipmapHelper.rewritesTransparentColors("somemod:entity/chest/normal"));
        assertFalse(MipmapHelper.rewritesTransparentColors("minecraft:entity_leaves/oak"));
        assertFalse(MipmapHelper.rewritesTransparentColors("minecraft:items/apple"));
        assertFalse(MipmapHelper.rewritesTransparentColors(null));
    }
}
