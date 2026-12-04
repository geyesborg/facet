/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaTerrain;

import net.minecraft.client.renderer.ChunkRenderContainer;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.BlockRenderLayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla's per-layer visible-chunk list: the Java terrain path's draw list. */
@Mixin(ChunkRenderContainer.class)
public abstract class ChunkRenderContainerMixin {

    @Inject(method = "initialize", at = @At("HEAD"))
    private void rvView(double x, double y, double z, CallbackInfo ci) {
        JavaTerrain.view(x, y, z);
    }

    @Inject(method = "addRenderChunk", at = @At("HEAD"))
    private void rvAdd(RenderChunk chunk, BlockRenderLayer layer, CallbackInfo ci) {
        JavaTerrain.add(chunk, layer);
    }
}
