/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.wgpu.WGPUStringView;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Small shared helpers for the Java-owned wgpu-native backend. */
public final class Wgpu {
    public static final long BUFFER_USAGE_MAP_READ = 0x1L;
    public static final long BUFFER_USAGE_COPY_SRC = 0x4L;
    public static final long BUFFER_USAGE_COPY_DST = 0x8L;
    public static final long BUFFER_USAGE_INDEX = 0x10L;
    public static final long BUFFER_USAGE_VERTEX = 0x20L;
    public static final long BUFFER_USAGE_UNIFORM = 0x40L;
    public static final long BUFFER_USAGE_STORAGE = 0x80L;
    public static final long BUFFER_USAGE_INDIRECT = 0x100L;

    public static final long TEXTURE_USAGE_COPY_SRC = 0x1L;
    public static final long TEXTURE_USAGE_COPY_DST = 0x2L;
    public static final long TEXTURE_USAGE_TEXTURE_BINDING = 0x4L;
    public static final long TEXTURE_USAGE_RENDER_ATTACHMENT = 0x10L;

    public static final long SHADER_STAGE_VERTEX = 0x1L;
    public static final long SHADER_STAGE_FRAGMENT = 0x2L;
    public static final long SHADER_STAGE_COMPUTE = 0x4L;

    private Wgpu() {
    }

    /** Loads the pinned bundled library, or an explicit file for local experiments. */
    public static void loadLibrary(String override) throws IOException {
        if (override != null && !override.isBlank()) {
            System.load(Path.of(override).toAbsolutePath().toString());
            return;
        }
        String fileName = "wgpu_native.dll";
        try (InputStream in = Wgpu.class.getResourceAsStream("/natives/" + fileName)) {
            if (in == null) {
                throw new IOException("natives/" + fileName + " is missing from the mod jar");
            }
            Path extracted = Files.createTempDirectory("rustvulkan-wgpu-").resolve(fileName);
            Files.copy(in, extracted, StandardCopyOption.REPLACE_EXISTING);
            extracted.toFile().deleteOnExit();
            System.load(extracted.toString());
        }
    }

    public static MemorySegment require(MemorySegment segment, String name) {
        if (segment == null || segment.equals(MemorySegment.NULL)) {
            throw new IllegalStateException(name + " returned null");
        }
        return segment;
    }

    /** Depth state for painter-ordered GUI pipelines running in a pass that has
     * a depth attachment (items write depth): never test, never write. Everything
     * these pipelines draw composites strictly in emission order. Stencil faces
     * are explicit wgpu-crate defaults — zeroed enum fields read as Undefined,
     * which validates erratically across wgpu-native versions. */
    public static MemorySegment depthOff(Arena arena) {
        MemorySegment state = arena.allocate(com.rustvulkan.wgpu.WGPUDepthStencilState.layout()).fill((byte) 0);
        com.rustvulkan.wgpu.WGPUDepthStencilState.format(state,
                com.rustvulkan.wgpu.WebGPU.WGPUTextureFormat_Depth32Float());
        com.rustvulkan.wgpu.WGPUDepthStencilState.depthWriteEnabled(state, 0);
        com.rustvulkan.wgpu.WGPUDepthStencilState.depthCompare(state,
                com.rustvulkan.wgpu.WebGPU.WGPUCompareFunction_Always());
        stencilDefaults(com.rustvulkan.wgpu.WGPUDepthStencilState.stencilFront(state));
        stencilDefaults(com.rustvulkan.wgpu.WGPUDepthStencilState.stencilBack(state));
        return state;
    }

    /** Depth-tested counterpart of {@link #depthOff}: fixed-function depth
     * replication for mesh draws whose GL state enables the test — compare and
     * write replicated per draw. */
    public static MemorySegment depthOn(Arena arena, int compare, boolean write) {
        MemorySegment state = arena.allocate(com.rustvulkan.wgpu.WGPUDepthStencilState.layout()).fill((byte) 0);
        com.rustvulkan.wgpu.WGPUDepthStencilState.format(state,
                com.rustvulkan.wgpu.WebGPU.WGPUTextureFormat_Depth32Float());
        com.rustvulkan.wgpu.WGPUDepthStencilState.depthWriteEnabled(state, write ? 1 : 0);
        com.rustvulkan.wgpu.WGPUDepthStencilState.depthCompare(state, compare);
        stencilDefaults(com.rustvulkan.wgpu.WGPUDepthStencilState.stencilFront(state));
        stencilDefaults(com.rustvulkan.wgpu.WGPUDepthStencilState.stencilBack(state));
        return state;
    }

    static void stencilDefaults(MemorySegment face) {
        com.rustvulkan.wgpu.WGPUStencilFaceState.compare(face, com.rustvulkan.wgpu.WebGPU.WGPUCompareFunction_Always());
        com.rustvulkan.wgpu.WGPUStencilFaceState.failOp(face, com.rustvulkan.wgpu.WebGPU.WGPUStencilOperation_Keep());
        com.rustvulkan.wgpu.WGPUStencilFaceState.depthFailOp(face, com.rustvulkan.wgpu.WebGPU.WGPUStencilOperation_Keep());
        com.rustvulkan.wgpu.WGPUStencilFaceState.passOp(face, com.rustvulkan.wgpu.WebGPU.WGPUStencilOperation_Keep());
    }

    /** wgpu-native string views are explicitly length-counted, not NUL-terminated. */
    public static MemorySegment stringView(Arena arena, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        MemorySegment data = arena.allocate(bytes.length);
        MemorySegment.copy(bytes, 0, data, ValueLayout.JAVA_BYTE, 0L, bytes.length);
        MemorySegment view = arena.allocate(WGPUStringView.layout()).fill((byte) 0);
        WGPUStringView.data(view, data);
        WGPUStringView.length(view, bytes.length);
        return view;
    }

    public static String stringView(MemorySegment view) {
        MemorySegment data = WGPUStringView.data(view);
        long length = WGPUStringView.length(view);
        if (data == null || data.equals(MemorySegment.NULL) || length <= 0) {
            return "";
        }
        if (length == -1L) {
            length = 4096;
        }
        return new String(data.reinterpret(length).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
    }
}
