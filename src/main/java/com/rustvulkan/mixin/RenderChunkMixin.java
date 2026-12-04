/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaTerrain;

import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.JavaMesher;
import net.minecraft.client.renderer.chunk.RenderChunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times vanilla's chunk compile (worker threads) for the Java-vs-Rust meshing
 * decision, and hands the compile to {@link JavaMesher} when enabled. */
@Mixin(RenderChunk.class)
public abstract class RenderChunkMixin {

    @Inject(method = "rebuildChunk", at = @At("HEAD"), cancellable = true)
    private void rvCompileStart(float x, float y, float z, ChunkCompileTaskGenerator generator,
            CallbackInfo ci) {
        JavaTerrain.compileStart();
        if (JavaMesher.rebuild((RenderChunk) (Object) this, x, y, z, generator)) {
            JavaTerrain.compileEnd();
            ci.cancel();
        }
    }

    @Inject(method = "rebuildChunk", at = @At("RETURN"))
    private void rvCompileEnd(float x, float y, float z, ChunkCompileTaskGenerator generator,
            CallbackInfo ci) {
        JavaTerrain.compileEnd();
    }
}
