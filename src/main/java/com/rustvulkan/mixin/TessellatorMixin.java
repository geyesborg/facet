/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.EntityCapture;
import com.rustvulkan.GuiCapture;

import net.minecraft.client.renderer.Tessellator;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Entity and GUI-scope capture run before {@code finishDrawing}: GuiQuadCapture
 * can write unconvertible claimed quads back into the buffer, and the write-backs
 * must count in the draw. The tessDrawDepth bracket tells the
 * {@link WorldVertexBufferUploaderMixin} hook to skip draws routed through here —
 * it only captures draws that bypass the tessellator (Forge's FastTESR drawBatch). */
@Mixin(Tessellator.class)
public abstract class TessellatorMixin {

    @Inject(method = "draw", at = @At("HEAD"))
    private void rustvulkan$onDraw(CallbackInfo ci) {
        EntityCapture.tessDrawEnter();
        // Field shadows aren't remapped by this build's refmap; the public getter is.
        EntityCapture.onDraw(((Tessellator) (Object) this).getBuffer());
        GuiCapture.onDraw(((Tessellator) (Object) this).getBuffer());
    }

    @Inject(method = "draw", at = @At("RETURN"))
    private void rustvulkan$afterDraw(CallbackInfo ci) {
        EntityCapture.tessDrawExit();
    }
}
