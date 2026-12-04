/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUSurfaceTexture;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Owned result of one surface acquire. The acquired texture is always released
 * by {@link #close()}, including error paths where rendering or presentation
 * fails. This is load-bearing: wgpu-native panics if the surface is configured
 * while an acquired texture is still alive, and Rust panics cannot be caught by
 * Java.
 */
public final class GpuSurfaceFrame implements AutoCloseable {
    private final MemorySegment surface;
    private final int status;
    private MemorySegment texture;
    private MemorySegment view = MemorySegment.NULL;
    private boolean presented;
    private boolean closed;

    private GpuSurfaceFrame(MemorySegment surface, int status, MemorySegment texture) {
        this.surface = surface;
        this.status = status;
        this.texture = texture;
    }

    /** Acquires the current texture. {@code scratch} only has to outlive this call. */
    public static GpuSurfaceFrame acquire(MemorySegment surface, Arena scratch) {
        MemorySegment surfaceTexture = scratch.allocate(WGPUSurfaceTexture.layout()).fill((byte) 0);
        WebGPU.wgpuSurfaceGetCurrentTexture(surface, surfaceTexture);
        int status = WGPUSurfaceTexture.status(surfaceTexture);
        MemorySegment texture = WGPUSurfaceTexture.texture(surfaceTexture);
        return new GpuSurfaceFrame(surface, status, texture);
    }

    public int status() {
        return status;
    }

    public boolean usable() {
        return status == WebGPU.WGPUSurfaceGetCurrentTextureStatus_SuccessOptimal()
                || status == WebGPU.WGPUSurfaceGetCurrentTextureStatus_SuccessSuboptimal();
    }

    public boolean shouldReconfigure() {
        return status == WebGPU.WGPUSurfaceGetCurrentTextureStatus_Outdated()
                || status == WebGPU.WGPUSurfaceGetCurrentTextureStatus_Lost()
                || status == WebGPU.WGPUSurfaceGetCurrentTextureStatus_Error();
    }

    public MemorySegment texture() {
        return texture;
    }

    /** Creates or returns the frame's default texture view. */
    public MemorySegment view() {
        if (view.equals(MemorySegment.NULL)) {
            view = Wgpu.require(WebGPU.wgpuTextureCreateView(texture, MemorySegment.NULL), "surface texture view");
        }
        return view;
    }

    /** Presents the acquired texture. The texture reference remains owned by this frame. */
    public int present() {
        int result = WebGPU.wgpuSurfacePresent(surface);
        if (result == WebGPU.WGPUStatus_Success()) {
            presented = true;
        }
        return result;
    }

    public boolean presented() {
        return presented;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (!view.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureViewRelease(view);
            view = MemorySegment.NULL;
        }
        if (!texture.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureRelease(texture);
            texture = MemorySegment.NULL;
        }
    }
}
