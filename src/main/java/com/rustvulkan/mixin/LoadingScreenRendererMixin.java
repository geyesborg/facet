/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.LoadingScreenRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The world-load progress screen draws and swaps inside {@code loadWorld}'s
 * blocking loop, outside {@code updateCameraAndRender} — bracket each pass with
 * a synthetic frame so its draws reach the native renderer. */
@Mixin(LoadingScreenRenderer.class)
public abstract class LoadingScreenRendererMixin {

    @Inject(method = "func_73718_a", at = @At("HEAD"), remap = false)
    private void rustvulkan$loadingBegin(CallbackInfo ci) {
        GuiCapture.loadingFrame();
    }

    @Inject(method = "func_73718_a", at = @At("RETURN"), remap = false)
    private void rustvulkan$loadingEnd(CallbackInfo ci) {
        GuiCapture.loadingFrameEnd();
    }

}
