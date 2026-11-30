package org.soutalab.celtium.forge.mixin.terrain;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.color.IBlockColor;
import org.soutalab.celtium.forge.terrain.ForgeBlockFaceData;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BlockColors.class)
public abstract class BlockColorsRegistrationMixin {
    @WrapMethod(method = {"registerBlockColorHandler", "func_186722_a"}, require = 1)
    private void facet$invalidateColumnTintClassification(IBlockColor handler, Block[] blocks,
                                                         Operation<Void> original) {
        try {
            original.call(handler, blocks);
        } finally {
            // An invalid later block in the array can throw after earlier handlers were installed.
            ForgeBlockFaceData.blockColorsRegistered();
        }
    }
}
