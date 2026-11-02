/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import com.geyesborg.rustvulkan.EntityCapture;

import net.minecraft.client.renderer.Tessellator;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes every immediate-mode draw (entities, TESRs, particles, display-list compilation). */
@Mixin(Tessellator.class)
public abstract class TessellatorMixin {

    @Inject(method = "draw", at = @At("HEAD"))
    private void rustvulkan$onDraw(CallbackInfo ci) {
        // Field shadows aren't remapped by this build's refmap; the public getter is.
        EntityCapture.onDraw(((Tessellator) (Object) this).getBuffer());
    }

}
