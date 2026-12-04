/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaModelCapture;

import net.minecraft.client.model.ModelRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A drawn part is observed here, not assumed from the box list — the model's
 * own draw selection (multipass parts, conditional parts, render overrides)
 * decides pose visibility. Replace mode cancels the GL draw; children render
 * inside the parent's body so {@code partDrawn} marks the subtree. */
@Mixin(ModelRenderer.class)
public abstract class ModelRendererMixin implements com.rustvulkan.NodeIndexed {
    @org.spongepowered.asm.mixin.Unique
    private int rv$nodeModel;
    @org.spongepowered.asm.mixin.Unique
    private int rv$node = -1;

    @Override
    public int rvNode(int model) {
        return rv$nodeModel == model ? rv$node : -1;
    }

    @Override
    public void rvSetNode(int model, int node) {
        rv$nodeModel = model;
        rv$node = node;
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$part(float scale, CallbackInfo ci) {
        if (JavaModelCapture.partDrawn((ModelRenderer) (Object) this, scale)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderWithRotation", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$partRotated(float scale, CallbackInfo ci) {
        if (JavaModelCapture.partDrawn((ModelRenderer) (Object) this, scale)) {
            ci.cancel();
        }
    }
}
