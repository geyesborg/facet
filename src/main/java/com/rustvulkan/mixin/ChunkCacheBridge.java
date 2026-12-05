/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.world.ChunkCache;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The GPU section store's resident mode needs the exact Chunk objects the
 * compile's ChunkCache captured to detect a column being unloaded/reloaded
 * between snapshot and dispatch. */
@Mixin(ChunkCache.class)
public interface ChunkCacheBridge {
    @Accessor("chunkX") int rvChunkX();

    @Accessor("chunkZ") int rvChunkZ();

    @Accessor("chunkArray") Chunk[][] rvChunkArray();
}
