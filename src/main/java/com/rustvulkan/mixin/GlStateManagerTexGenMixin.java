/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.TexGen;

import net.minecraft.client.renderer.GlStateManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

/** Texture-coordinate generation state ({@code glTexGen}), as the game sets it
 * through {@code GlStateManager}: the mesh floor generates the coordinates
 * itself (the end portal and end gateway are drawn this way). */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerTexGenMixin {

    @Inject(method = "texGen(Lnet/minecraft/client/renderer/GlStateManager$TexGen;I)V", at = @At("HEAD"))
    private static void rvTexGenMode(GlStateManager.TexGen coordinate, int mode, CallbackInfo ci) {
        TexGen.mode(coordinate.ordinal(), mode);
    }

    @Inject(method = "texGen(Lnet/minecraft/client/renderer/GlStateManager$TexGen;ILjava/nio/FloatBuffer;)V",
            at = @At("HEAD"))
    private static void rvTexGenPlane(GlStateManager.TexGen coordinate, int pname, FloatBuffer params,
            CallbackInfo ci) {
        TexGen.plane(coordinate.ordinal(), pname, params);
    }

    @Inject(method = "enableTexGenCoord", at = @At("HEAD"))
    private static void rvTexGenOn(GlStateManager.TexGen coordinate, CallbackInfo ci) {
        TexGen.enabled(coordinate.ordinal(), true);
    }

    @Inject(method = "disableTexGenCoord", at = @At("HEAD"))
    private static void rvTexGenOff(GlStateManager.TexGen coordinate, CallbackInfo ci) {
        TexGen.enabled(coordinate.ordinal(), false);
    }
}
