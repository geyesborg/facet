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
public abstract class RenderChunkMixin implements com.rustvulkan.TerrainChunk {

    @org.spongepowered.asm.mixin.Unique
    private long rvStamp = -1L;
    @org.spongepowered.asm.mixin.Unique
    private int rvX;
    @org.spongepowered.asm.mixin.Unique
    private int rvY;
    @org.spongepowered.asm.mixin.Unique
    private int rvZ;
    @org.spongepowered.asm.mixin.Unique
    private long rvEntry0 = -1L;
    @org.spongepowered.asm.mixin.Unique
    private long rvEntry1 = -1L;
    @org.spongepowered.asm.mixin.Unique
    private long rvEntry2 = -1L;
    @org.spongepowered.asm.mixin.Unique
    private long rvEntry3 = -1L;

    @Override
    public long rvStamp() {
        return rvStamp;
    }

    @Override
    public void rvInvalidate() {
        rvStamp = -1L;
    }

    @Override
    public long rvEntry(int layer) {
        return layer == 0 ? rvEntry0 : layer == 1 ? rvEntry1 : layer == 2 ? rvEntry2 : rvEntry3;
    }

    @Override
    public int rvX() {
        return rvX;
    }

    @Override
    public int rvY() {
        return rvY;
    }

    @Override
    public int rvZ() {
        return rvZ;
    }

    @Override
    public int[] rvGroups(int layer) {
        return layer == 0 ? rvGroups0 : layer == 1 ? rvGroups1 : layer == 2 ? rvGroups2 : null;
    }

    @org.spongepowered.asm.mixin.Unique
    private int[] rvGroups0;
    @org.spongepowered.asm.mixin.Unique
    private int[] rvGroups1;
    @org.spongepowered.asm.mixin.Unique
    private int[] rvGroups2;

    @Override
    public void rvSet(long stamp, int x, int y, int z, long solid, long cutoutMipped, long cutout,
            long translucent, int[] solidGroups, int[] cutoutMippedGroups, int[] cutoutGroups) {
        rvGroups0 = solidGroups;
        rvGroups1 = cutoutMippedGroups;
        rvGroups2 = cutoutGroups;
        rvStamp = stamp;
        rvX = x;
        rvY = y;
        rvZ = z;
        rvEntry0 = solid;
        rvEntry1 = cutoutMipped;
        rvEntry2 = cutout;
        rvEntry3 = translucent;
    }

    /** The chunk moved to another position: what was cached is void. */
    @Inject(method = "setPosition", at = @At("HEAD"))
    private void rvMoved(int x, int y, int z, CallbackInfo ci) {
        rvStamp = -1L;
    }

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
