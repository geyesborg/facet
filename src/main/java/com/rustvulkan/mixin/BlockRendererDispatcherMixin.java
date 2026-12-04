/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaModelCapture;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockRendererDispatcher;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code renderBlockBrightness} is the block-as-item funnel — falling
 * blocks, primed TNT, minecart contents and enderman-held blocks all draw
 * through it inside entity scopes, so they pose as flat baked models the
 * same way {@code RenderItem}'s quads do. */
@Mixin(BlockRendererDispatcher.class)
public abstract class BlockRendererDispatcherMixin {
    @Inject(method = "renderBlockBrightness(Lnet/minecraft/block/state/IBlockState;F)V",
            at = @At("HEAD"), cancellable = true)
    private void rustvulkan$blockModel(IBlockState state, float brightness, CallbackInfo ci) {
        if (JavaModelCapture.blockModel(state, brightness) && JavaModelCapture.replaceMode()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderBlockBrightness(Lnet/minecraft/block/state/IBlockState;F)V",
            at = @At("RETURN"))
    private void rustvulkan$blockModelEnd(IBlockState state, float brightness, CallbackInfo ci) {
        JavaModelCapture.flatModelEnd();
    }
}
