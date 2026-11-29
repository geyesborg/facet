package org.soutalab.celtium.forge.mixin.terrain;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.color.IBlockColor;
import org.soutalab.celtium.forge.terrain.ForgeBlockFaceData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockColors.class)
public abstract class BlockColorsRegistrationMixin {
    @Inject(method = "registerBlockColorHandler", at = @At("RETURN"))
    private void facet$invalidateColumnTintClassification(IBlockColor handler, Block[] blocks, CallbackInfo ci) {
        ForgeBlockFaceData.blockColorsRegistered();
    }
}
