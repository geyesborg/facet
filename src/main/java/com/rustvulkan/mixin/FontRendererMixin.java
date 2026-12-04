/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.IResourceManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Semantic font feed: per-glyph records at each glyph's glBegin replace the
 * captured immediate quads (suppressed while inside {@code renderChar}). Rust
 * regenerates the quads from the exported metrics. */
@Mixin(FontRenderer.class)
public abstract class FontRendererMixin {
    /** Native text: the whole string goes to {@link com.rustvulkan.TextCapture}
     * and vanilla's per-glyph GL loop is skipped; uncovered strings fall through. */
    @Inject(method = "renderString", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$nativeText(String text, float x, float y, int color, boolean shadow,
            CallbackInfoReturnable<Integer> cir) {
        Integer end = com.rustvulkan.TextCapture.renderString((FontRenderer) (Object) this, text, x, y, color, shadow);
        if (end != null) {
            cir.setReturnValue(end);
        }
    }

    @Inject(method = "resetStyles", at = @At("HEAD"))
    private void rustvulkan$resetStyles(CallbackInfo ci) {
        com.rustvulkan.TextCapture.resetStyles();
    }


    @Inject(method = "renderChar", at = @At("HEAD"))
    private void rustvulkan$fontEnter(char c, boolean italic, CallbackInfoReturnable<Float> cir) {
        FontRendererAccessor self = (FontRendererAccessor) this;
        GuiCapture.fontMetrics(self.rvCharWidth(), self.rvGlyphWidth());
        GuiCapture.fontEnter();
    }

    @Inject(method = "renderChar", at = @At("RETURN"))
    private void rustvulkan$fontExit(char c, boolean italic, CallbackInfoReturnable<Float> cir) {
        GuiCapture.fontExit();
    }

    @Inject(method = "renderUnicodeChar", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;glBegin(I)V"))
    private void rustvulkan$unicodeGlyph(char c, boolean italic, CallbackInfoReturnable<Float> cir) {
        FontRendererAccessor self = (FontRendererAccessor) this;
        GuiCapture.glyph(c | ((italic ? 2 : 0) << 16), self.rvPosX(), self.rvPosY());
    }

    @Inject(method = "renderDefaultChar", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;glBegin(I)V"))
    private void rustvulkan$defaultGlyph(int c, boolean italic, CallbackInfoReturnable<Float> cir) {
        FontRendererAccessor self = (FontRendererAccessor) this;
        GuiCapture.glyph(c | ((1 | (italic ? 2 : 0)) << 16), self.rvPosX(), self.rvPosY());
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void rustvulkan$fontMetrics(IResourceManager manager, CallbackInfo ci) {
        FontRendererAccessor self = (FontRendererAccessor) this;
        GuiCapture.fontMetricsReloaded(self.rvCharWidth(), self.rvGlyphWidth());
    }
}
