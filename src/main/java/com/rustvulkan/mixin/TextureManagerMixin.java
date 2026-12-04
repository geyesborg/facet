/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.EntityTextures;

import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records the resource behind each bound texture so capture can hand Rust an
 * asset path (tag 28) instead of reading pixels back over GL. */
@Mixin(TextureManager.class)
public abstract class TextureManagerMixin {

    @Inject(method = "bindTexture", at = @At("RETURN"))
    private void rustvulkan$bindTexture(ResourceLocation location, CallbackInfo ci) {
        EntityTextures.resourceBound(((TextureManager) (Object) this).getTexture(location));
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void rustvulkan$reload(net.minecraft.client.resources.IResourceManager manager, CallbackInfo ci) {
        EntityTextures.resourcesReloaded();
    }
}
