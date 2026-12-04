/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaModelCapture;

import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The (model, stack) {@code renderModel} overload is the world-render path —
 * GUI items use {@code (model, int, stack)} and the glint pass {@code
 * (model, int)} — so cancelling here replaces only in-world/held items while
 * enchant glints keep their animated captured draw. */
@Mixin(RenderItem.class)
public abstract class RenderItemMixin {
    @Inject(method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;Lnet/minecraft/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true)
    private void rustvulkan$itemModel(IBakedModel model, ItemStack stack, CallbackInfo ci) {
        if (JavaModelCapture.itemModel(stack, model) && JavaModelCapture.replaceMode()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;Lnet/minecraft/item/ItemStack;)V",
            at = @At("RETURN"))
    private void rustvulkan$itemModelEnd(IBakedModel model, ItemStack stack, CallbackInfo ci) {
        JavaModelCapture.flatModelEnd();
    }

    /** The (model, int) overload is the enchant-glint redraw — it rides the
     * same flat-pose wire with the animated texture matrix in the material. */
    @Inject(method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;I)V",
            at = @At("HEAD"), cancellable = true)
    private void rustvulkan$glintModel(IBakedModel model, int color, CallbackInfo ci) {
        if (JavaModelCapture.glintModel(model, color) && JavaModelCapture.replaceMode()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;I)V",
            at = @At("RETURN"))
    private void rustvulkan$glintModelEnd(IBakedModel model, int color, CallbackInfo ci) {
        JavaModelCapture.flatModelEnd();
    }

    /** Item overlays' solid quads (durability bars, cooldowns) — a plain
     * coloured rect at z 0 — take the semantic rect record. */
    @Inject(method = "draw", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$overlayRect(net.minecraft.client.renderer.BufferBuilder renderer, int x, int y,
            int width, int height, int red, int green, int blue, int alpha, CallbackInfo ci) {
        int color = (alpha & 255) << 24 | (red & 255) << 16 | (green & 255) << 8 | (blue & 255);
        if (com.rustvulkan.GuiCapture.rect(com.rustvulkan.GuiCapture.RECT_SOLID, x, y, x + width, y + height, 0.0F,
                0.0F, 0.0F, 0.0F, 0.0F, color, color)) {
            ci.cancel();
        }
    }
}
