/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Two FBO signals for the feed: which Framebuffer object the draws aim at
 * (offscreen passes never reach the surface) and whether a framebufferRender
 * blit's source is the main framebuffer (its content is already the feed —
 * replaying that blit would only double the frame). Other-source blits like
 * the main-menu panorama emit with a fresh texture readback. */
@Mixin(Framebuffer.class)
public abstract class FramebufferMixin {

    @Inject(method = "func_147610_a", at = @At("HEAD"), remap = false)
    private void rustvulkan$bind(boolean setViewport, CallbackInfo ci) {
        GuiCapture.fboTarget((Framebuffer) (Object) this);
    }

    @Inject(method = "func_147609_e", at = @At("HEAD"), remap = false)
    private void rustvulkan$unbind(CallbackInfo ci) {
        GuiCapture.fboTarget(null);
    }

    @Inject(method = "func_178038_a", at = @At("HEAD"), remap = false)
    private void rustvulkan$blitBegin(int width, int height, boolean blend, CallbackInfo ci) {
        GuiCapture.fboBlit(true, (Object) this == Minecraft.getMinecraft().getFramebuffer());
    }

    @Inject(method = "func_178038_a", at = @At("RETURN"), remap = false)
    private void rustvulkan$blitEnd(int width, int height, boolean blend, CallbackInfo ci) {
        GuiCapture.fboBlit(false, false);
    }

}
