/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import com.geyesborg.rustvulkan.EntityCapture;

import net.minecraft.client.renderer.GlStateManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes display-list replays (compiled model boxes). */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerMixin {

    @Inject(method = "callList", at = @At("HEAD"))
    private static void rustvulkan$onCallList(int list, CallbackInfo ci) {
        EntityCapture.onCallList(list);
    }

    @Inject(method = "glNewList", at = @At("HEAD"))
    private static void rustvulkan$onNewList(int list, int mode, CallbackInfo ci) {
        EntityCapture.beginCompile(list);
    }

    @Inject(method = "glEndList", at = @At("RETURN"))
    private static void rustvulkan$onEndList(CallbackInfo ci) {
        EntityCapture.endCompile();
    }

}
