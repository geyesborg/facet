package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.util.MipmapHelper;

/**
 * The sprites Facet registers for connected textures get the same transparent-pixel colour
 * rewrite as the block textures they are cut from, so filtering cannot blend the colour stored
 * in their fully transparent pixels into a cutout texture's edges.
 */
class CtmTileMipColorsContractTest {

    @Test
    void ctmModCellsTakeTheRewrite() {
        // A quarter of Chisel's bookshelf texture, as cellSprite names it.
        assertTrue(MipmapHelper.rewritesTransparentColors(
                CtmAtlas.spriteName(new ResourceLocation("facet", "ctm_mod/mod2/0.png"))));
    }

    @Test
    void resourcePackTilesTakeTheRewrite() {
        assertTrue(MipmapHelper.rewritesTransparentColors(
                CtmAtlas.spriteName(new ResourceLocation("minecraft", "mcpatcher/ctm/glass/1.png"))));
    }

    @Test
    void theExistingRuleIsUnchanged() {
        assertTrue(MipmapHelper.rewritesTransparentColors("chisel:blocks/bookshelf/redtomes"));
        assertTrue(MipmapHelper.rewritesTransparentColors("minecraft:blocks/glass"));
        assertFalse(MipmapHelper.rewritesTransparentColors("minecraft:items/apple"));
        assertFalse(MipmapHelper.rewritesTransparentColors("minecraft:blocks/leaves_oak"));
        assertFalse(MipmapHelper.rewritesTransparentColors(
                CtmAtlas.spriteName(new ResourceLocation("minecraft", "mcpatcher/ctm/leaves/1.png"))));
        assertFalse(MipmapHelper.rewritesTransparentColors(null));
    }
}
