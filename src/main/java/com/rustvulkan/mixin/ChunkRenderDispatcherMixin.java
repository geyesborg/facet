/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.javagpu.GpuMeshAsync;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.BlockRenderLayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Async GPU mesh materialization. uploadChunk re-enters itself on the client
 * thread through the deferred upload queue, so a HEAD injection gated on the
 * client thread runs immediately before vanilla reads the BufferBuilder —
 * the latest possible point, a full compile-to-upload window after the
 * worker enqueued the section. Worker-thread invocations (the queueing call
 * itself) pass through untouched.
 */
@Mixin(ChunkRenderDispatcher.class)
public abstract class ChunkRenderDispatcherMixin {

    @Inject(method = "uploadChunk", at = @At("HEAD"))
    private void rv$gpuMeshInject(BlockRenderLayer layer, BufferBuilder builder, RenderChunk renderChunk,
            CompiledChunk compiledChunk, double distanceSq, CallbackInfoReturnable<?> ci) {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            // The layer of the vertex-buffer upload this call is about to make.
            com.rustvulkan.JavaTerrain.uploadLayer(layer.ordinal());
            if (GpuMeshAsync.pending(builder)) {
                GpuMeshAsync.inject(layer, builder, compiledChunk, renderChunk);
            }
        }
    }

    @Inject(method = "uploadChunk", at = @At("RETURN"))
    private void rvUploadLayerEnd(BlockRenderLayer layer, BufferBuilder builder, RenderChunk renderChunk,
            CompiledChunk compiledChunk, double distanceSq, CallbackInfoReturnable<?> ci) {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            com.rustvulkan.JavaTerrain.uploadLayer(-1);
        }
    }
}
