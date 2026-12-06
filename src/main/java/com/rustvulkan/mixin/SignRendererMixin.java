/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.SignTextCapture;

import net.minecraft.client.renderer.tileentity.TileEntitySignRenderer;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.math.BlockPos;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sign text capture: the renderer still runs (the sign post model and the
 * face transform must execute) while its glyph stream is collected for the
 * Java renderer — same treatment as nameplates. */
@Mixin(TileEntitySignRenderer.class)
public abstract class SignRendererMixin {

    @Inject(method = "render", at = @At("HEAD"))
    private void rustvulkan$signBegin(TileEntitySign te, double x, double y, double z, float partialTicks,
            int destroyStage, float alpha, CallbackInfo ci) {
        SignTextCapture.begin(te == null ? BlockPos.ORIGIN : te.getPos());
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void rustvulkan$signEnd(TileEntitySign te, double x, double y, double z, float partialTicks,
            int destroyStage, float alpha, CallbackInfo ci) {
        SignTextCapture.end(x, y, z);
    }
}
