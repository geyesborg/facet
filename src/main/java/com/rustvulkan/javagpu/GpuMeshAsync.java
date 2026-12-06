/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;

/**
 * Deferred GPU mesh completion. The chunk worker enqueues the section and
 * finishes its compile without vertex bytes; the upload path — already a
 * deferred future running on the client thread, typically a frame or more
 * later — materializes the GPU output into the same BufferBuilder objects
 * vanilla then reads. See docs/GPU_MESHER.md "Async completion".
 *
 * Keying is per BufferBuilder because uploadChunk is per layer. Region
 * builders are pooled and reused across compiles, so every compile start
 * must clear its builders here before any new registration; a stale entry
 * from an aborted compile otherwise leaks into the reuse.
 */
public final class GpuMeshAsync {

    private GpuMeshAsync() {
    }

    /** One compile's shared pending state, referenced by each layer's builder. */
    private static final class Pending {
        final GpuMeshCompute.Handle handle;
        final float x;
        final float y;
        final float z;
        final BlockPos pos;

        Pending(GpuMeshCompute.Handle handle, float x, float y, float z, BlockPos pos) {
            this.handle = handle;
            this.x = x;
            this.y = y;
            this.z = z;
            this.pos = pos;
        }
    }

    private static final Map<BufferBuilder, Pending> PENDING = new IdentityHashMap<>();

    /** Compile start: drop anything a previous compile left on these builders. */
    public static synchronized void clearBuilders(Iterable<BufferBuilder> builders) {
        for (BufferBuilder builder : builders) {
            PENDING.remove(builder);
        }
    }

    public static synchronized void register(Iterable<BufferBuilder> builders, GpuMeshCompute.Handle handle,
            float x, float y, float z, BlockPos pos) {
        Pending pending = new Pending(handle, x, y, z, pos);
        for (BufferBuilder builder : builders) {
            PENDING.put(builder, pending);
        }
    }

    /** Whether this builder carries a not-yet-materialized GPU mesh. */
    public static synchronized boolean pending(BufferBuilder builder) {
        return PENDING.containsKey(builder);
    }

    /**
     * Client-thread upload-time injection: awaits the GPU batch (normally
     * long done), writes this layer's bytes into the builder exactly as the
     * synchronous worker path did — begin/translation, vertex data, the
     * translucent resort-state capture, finishDrawing — and marks the layer
     * used. A no-op when the builder is not a pending GPU compile or the
     * layer produced no vertices. The entry is consumed either way, so an
     * upload can never inject twice.
     */
    public static void inject(BlockRenderLayer layer, BufferBuilder builder, CompiledChunk compiled) {
        Pending pending;
        synchronized (GpuMeshAsync.class) {
            pending = PENDING.remove(builder);
        }
        if (pending == null) {
            return;
        }
        GpuMeshCompute.Result result = pending.handle.await();
        if (result.notDispatchable() || result.overflowed()) {
            throw new IllegalStateException("async GPU mesh failed: notDispatchable=" + result.notDispatchable()
                    + " overflowed=" + result.overflowed());
        }
        int j = layer.ordinal();
        if (result.layerVertices(j) == 0) {
            return;
        }
        builder.begin(7, net.minecraft.client.renderer.vertex.DefaultVertexFormats.BLOCK);
        builder.setTranslation(-pending.pos.getX(), -pending.pos.getY(), -pending.pos.getZ());
        builder.addVertexData(result.layerVertexData(j));
        if (layer == BlockRenderLayer.TRANSLUCENT) {
            builder.sortVertexData(pending.x, pending.y, pending.z);
            compiled.setState(builder.getVertexState());
        }
        builder.finishDrawing();
        ((com.rustvulkan.mixin.CompiledChunkAccessor) compiled).rvSetLayerUsed(layer);
    }
}
