/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaModelCapture;

import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Tile-entity renders get their own scope — signs, chests, banners, skulls,
 * beds, shulker boxes, books and modded TESRs draw {@code part.render} leaves
 * that join implicit emissions through {@code EntityModels.partOwner}. Fast
 * TESRs batch into a BufferBuilder instead and never reach this call. */
@Mixin(TileEntityRendererDispatcher.class)
public abstract class TileEntityRendererDispatcherMixin {
    @Redirect(method = "render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;render(Lnet/minecraft/tileentity/TileEntity;DDDFIF)V"))
    @SuppressWarnings("unchecked")
    private void rustvulkan$teScope(TileEntitySpecialRenderer<TileEntity> renderer, TileEntity tile,
            double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        JavaModelCapture.enter(tile, x, y, z);
        renderer.render(tile, x, y, z, partialTicks, destroyStage, alpha);
        JavaModelCapture.end(tile);
    }
}
