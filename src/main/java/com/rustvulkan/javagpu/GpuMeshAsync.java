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

        /** Aborted-compile cleanup: if the GPU result landed but no upload
         * ever consumed its staging buffer, release it here. Awaiting a done
         * handle does not block. Idempotent across the four builders sharing
         * this pending state. */
        void releaseStagingIfDone() {
            if (handle.isDone()) {
                try {
                    handle.await().releaseStaging();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static final Map<BufferBuilder, Pending> PENDING = new IdentityHashMap<>();

    /** Compile start: drop anything a previous compile left on these builders. */
    public static synchronized void clearBuilders(Iterable<BufferBuilder> builders) {
        for (BufferBuilder builder : builders) {
            Pending stale = PENDING.remove(builder);
            if (stale != null) {
                stale.releaseStagingIfDone();
            }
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
    /** A pending GPU-direct arena copy for one glBuffer, registered at
     * injection and consumed by JavaTerrain.uploaded when vanilla's (empty)
     * upload for the same buffer arrives moments later in the same call. */
    public static final class DirectCopy {
        public final java.lang.foreign.MemorySegment staging;
        public final long srcOffset;
        public final int vertices;

        DirectCopy(java.lang.foreign.MemorySegment staging, long srcOffset, int vertices) {
            this.staging = staging;
            this.srcOffset = srcOffset;
            this.vertices = vertices;
        }
    }

    private static final Map<Integer, DirectCopy> DIRECT = new java.util.HashMap<>();

    /** JavaTerrain.uploaded: the pending GPU-direct copy for this buffer, or
     * null. Consumed exactly once; the caller owns the staging reference and
     * must release it after encoding the copy. */
    public static synchronized DirectCopy takeDirect(int glBuffer) {
        return DIRECT.remove(glBuffer);
    }

    public static void inject(BlockRenderLayer layer, BufferBuilder builder, CompiledChunk compiled,
            net.minecraft.client.renderer.chunk.RenderChunk renderChunk) {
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
        if (j < 3 && !result.staging(j).equals(java.lang.foreign.MemorySegment.NULL)) {
            // Direct output: opaque layers never touch the CPU. Register the
            // staging copy against the upload's glBuffer; vanilla proceeds to
            // upload the empty builder and JavaTerrain.uploaded consumes the
            // registration instead. The layer is still marked used so the
            // compiled chunk renders the layer the copy will fill.
            int glBuffer = ((com.rustvulkan.mixin.VertexBufferAccessor) (Object)
                    renderChunk.getVertexBufferByLayer(j)).rvGlBufferId();
            java.lang.foreign.MemorySegment staging = result.takeStaging(j);
            synchronized (GpuMeshAsync.class) {
                DIRECT.put(glBuffer, new DirectCopy(staging, 0, result.layerVertices(j)));
            }
            ((com.rustvulkan.mixin.CompiledChunkAccessor) compiled).rvSetLayerUsed(layer);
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
