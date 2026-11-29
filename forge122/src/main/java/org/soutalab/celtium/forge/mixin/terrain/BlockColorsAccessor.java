package org.soutalab.celtium.forge.mixin.terrain;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.color.IBlockColor;
import net.minecraftforge.registries.IRegistryDelegate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/**
 * Facet's own read access to the block colour handler registry (Neon ruling Q11-3):
 * the R-112 column-tint-cache classification reads the registered handlers out of
 * this map at table build. The seat is deliberately Facet's own mixin package - the
 * identically shaped accessor under {@code org.soutalab.celtium.forge.mixin} is Celeritas
 * code and inside the zero-code removal scope of v0.4.0 condition (6), so no new
 * dependency is wired to it. Registration is the Facet package root scan in the
 * mixin plugin (the same mechanism as {@code ShaderPackFrameMixin}); an unlisted
 * name falls to the essential mechanism group in the patch gate, so this accessor
 * is never filtered out.
 */
@Mixin(BlockColors.class)
public interface BlockColorsAccessor {
    @Accessor("blockColorMap")
    Map<IRegistryDelegate<Block>, IBlockColor> getBlockColorMap();
}
