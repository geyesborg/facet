/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaTerrain;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.VboRenderList;
import net.minecraft.util.BlockRenderLayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla's per-chunk draw loop while the Java renderer draws the terrain.
 * The visible list already reached {@code JavaTerrain} through
 * {@code addRenderChunk}; the loop itself only pushes about ten GL calls per
 * chunk layer (a thousand layers a frame) into a GL implementation nothing
 * displays. Profiled at over 95 % of the client thread's allocation, around
 * half a gigabyte a second. The method's lasting effects are kept: the list
 * is emptied and the array-buffer binding and colour are reset.
 */
@Mixin(VboRenderList.class)
public abstract class VboRenderListMixin {
    @Inject(method = "renderChunkLayer", at = @At("HEAD"), cancellable = true)
    private void rvSkipChunkDraws(BlockRenderLayer layer, CallbackInfo ci) {
        if (JavaTerrain.drawsTerrain()) {
            OpenGlHelper.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, 0);
            GlStateManager.resetColor();
            ((ChunkRenderContainerAccessor) this).rvRenderChunks().clear();
            ci.cancel();
        }
    }
}
