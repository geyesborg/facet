/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.NativeRender;

import java.awt.image.BufferedImage;

import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.ScreenShotHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** F2 screenshots come from the image Rust presents: the GL framebuffer is never
 * shown (and doesn't exist at all GL-less), so reading it back gives an image
 * missing everything Rust draws. Falls back to vanilla when Rust can't deliver. */
@Mixin(ScreenShotHelper.class)
public abstract class ScreenShotHelperMixin {

    @Inject(method = "createScreenshot", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$rustScreenshot(int width, int height, Framebuffer framebuffer,
            CallbackInfoReturnable<BufferedImage> cir) {
        // The Java renderer owns the game window when it is active: its last
        // presented frame is the screenshot. The Rust window is hidden then.
        BufferedImage image = com.rustvulkan.JavaGpuProbe.active()
                ? com.rustvulkan.JavaGpuProbe.screenshot() : NativeRender.screenshot();
        if (image != null) {
            cir.setReturnValue(image);
        }
    }
}
