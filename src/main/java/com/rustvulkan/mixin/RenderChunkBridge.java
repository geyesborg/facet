/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Private members {@link com.rustvulkan.JavaMesher} needs to replace
 * {@code RenderChunk.rebuildChunk} with an equivalent single-pass compile. */
@Mixin(RenderChunk.class)
public interface RenderChunkBridge {
    @Accessor("worldView") ChunkCache rvWorldView();

    @Accessor("position") BlockPos.MutableBlockPos rvPosition();

    @Accessor("setTileEntities") Set<TileEntity> rvSetTileEntities();

    @Accessor("renderGlobal") RenderGlobal rvRenderGlobal();

    @Accessor("lockCompileTask") ReentrantLock rvLockCompileTask();

    @Invoker("preRenderBlocks") void rvPreRenderBlocks(BufferBuilder buffer, BlockPos pos);

    @Invoker("postRenderBlocks") void rvPostRenderBlocks(BlockRenderLayer layer, float x, float y, float z,
            BufferBuilder buffer, CompiledChunk chunk);
}
