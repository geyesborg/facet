/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla {@code Gui} helpers draw natively: text boxes, buttons, sliders,
 * settings screens, the HUD and most mod GUIs are built from them. Each helper
 * queues its rectangle ({@link GuiCapture#rect}) and is cancelled, so no
 * Tessellator work or GL draw happens. Helpers that change GL state themselves
 * re-apply the state they would have left behind, so callers see exactly what
 * vanilla leaves. Declined calls run vanilla through generic capture. */
@Mixin(Gui.class)
public abstract class GuiMixin {

    private static final float TEXEL = 0.00390625F;

    private float rustvulkan$z() {
        return ((GuiAccessor) (Object) this).rvZLevel();
    }

    @Inject(method = "drawRect", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$drawRect(int left, int top, int right, int bottom, int color, CallbackInfo ci) {
        // drawRect swaps so left/top hold the larger coordinates.
        int l = Math.max(left, right);
        int r = Math.min(left, right);
        int t = Math.max(top, bottom);
        int b = Math.min(top, bottom);
        com.rustvulkan.JavaGui.solid(l, t, r, b, color);
        if (GuiCapture.rect(GuiCapture.RECT_SOLID, l, t, r, b, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, color, color)) {
            ci.cancel();
            GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ZERO);
            GlStateManager.color((color >> 16 & 0xFF) / 255.0F, (color >> 8 & 0xFF) / 255.0F,
                    (color & 0xFF) / 255.0F, (color >> 24 & 0xFF) / 255.0F);
            GlStateManager.enableTexture2D();
            GlStateManager.disableBlend();
        }
    }

    @Inject(method = "drawGradientRect", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$drawGradientRect(int left, int top, int right, int bottom, int startColor, int endColor,
            CallbackInfo ci) {
        com.rustvulkan.JavaGui.gradient(left, top, right, bottom, startColor, endColor);
        if (GuiCapture.rect(GuiCapture.RECT_GRADIENT, left, top, right, bottom, rustvulkan$z(),
                0.0F, 0.0F, 0.0F, 0.0F, startColor, endColor)) {
            ci.cancel();
            GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ZERO);
            GlStateManager.shadeModel(7424);
            GlStateManager.disableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.enableTexture2D();
        }
    }

    @Inject(method = "drawTexturedModalRect(IIIIII)V", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$drawTexturedModalRect(int x, int y, int textureX, int textureY, int width, int height,
            CallbackInfo ci) {
        com.rustvulkan.JavaGui.textured(x, y, x + width, y + height,
                textureX * TEXEL, textureY * TEXEL, (textureX + width) * TEXEL, (textureY + height) * TEXEL);
        if (GuiCapture.rect(GuiCapture.RECT_TEXTURED, x, y, x + width, y + height, rustvulkan$z(),
                textureX * TEXEL, textureY * TEXEL, (textureX + width) * TEXEL, (textureY + height) * TEXEL, 0, 0)) {
            ci.cancel();
        }
    }

    @Inject(method = "drawTexturedModalRect(FFIIII)V", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$drawTexturedModalRectF(float x, float y, int minU, int minV, int maxU, int maxV,
            CallbackInfo ci) {
        com.rustvulkan.JavaGui.textured(x, y, x + maxU, y + maxV,
                minU * TEXEL, minV * TEXEL, (minU + maxU) * TEXEL, (minV + maxV) * TEXEL);
        if (GuiCapture.rect(GuiCapture.RECT_TEXTURED, x, y, x + maxU, y + maxV, rustvulkan$z(),
                minU * TEXEL, minV * TEXEL, (minU + maxU) * TEXEL, (minV + maxV) * TEXEL, 0, 0)) {
            ci.cancel();
        }
    }

    @Inject(method = "drawTexturedModalRect(IILnet/minecraft/client/renderer/texture/TextureAtlasSprite;II)V",
            at = @At("HEAD"), cancellable = true)
    private void rustvulkan$drawTexturedModalRectSprite(int x, int y, TextureAtlasSprite sprite, int width, int height,
            CallbackInfo ci) {
        com.rustvulkan.JavaGui.textured(x, y, x + width, y + height,
                sprite.getMinU(), sprite.getMinV(), sprite.getMaxU(), sprite.getMaxV());
        if (GuiCapture.rect(GuiCapture.RECT_TEXTURED, x, y, x + width, y + height, rustvulkan$z(),
                sprite.getMinU(), sprite.getMinV(), sprite.getMaxU(), sprite.getMaxV(), 0, 0)) {
            ci.cancel();
        }
    }

    @Inject(method = "drawModalRectWithCustomSizedTexture", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$drawModalRect(int x, int y, float u, float v, int width, int height,
            float textureWidth, float textureHeight, CallbackInfo ci) {
        float f = 1.0F / textureWidth;
        float f1 = 1.0F / textureHeight;
        com.rustvulkan.JavaGui.textured(x, y, x + width, y + height,
                u * f, v * f1, (u + width) * f, (v + height) * f1);
        if (GuiCapture.rect(GuiCapture.RECT_TEXTURED, x, y, x + width, y + height, 0.0F,
                u * f, v * f1, (u + width) * f, (v + height) * f1, 0, 0)) {
            ci.cancel();
        }
    }

    @Inject(method = "drawScaledCustomSizeModalRect", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$drawScaledModalRect(int x, int y, float u, float v, int uWidth, int vHeight,
            int width, int height, float tileWidth, float tileHeight, CallbackInfo ci) {
        float f = 1.0F / tileWidth;
        float f1 = 1.0F / tileHeight;
        com.rustvulkan.JavaGui.textured(x, y, x + width, y + height,
                u * f, v * f1, (u + uWidth) * f, (v + vHeight) * f1);
        if (GuiCapture.rect(GuiCapture.RECT_TEXTURED, x, y, x + width, y + height, 0.0F,
                u * f, v * f1, (u + uWidth) * f, (v + vHeight) * f1, 0, 0)) {
            ci.cancel();
        }
    }

}
