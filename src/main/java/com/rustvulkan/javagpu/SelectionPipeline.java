/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUBindGroupDescriptor;
import com.rustvulkan.wgpu.WGPUBindGroupEntry;
import com.rustvulkan.wgpu.WGPUBindGroupLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry;
import com.rustvulkan.wgpu.WGPUBlendComponent;
import com.rustvulkan.wgpu.WGPUBlendState;
import com.rustvulkan.wgpu.WGPUBufferBindingLayout;
import com.rustvulkan.wgpu.WGPUBufferDescriptor;
import com.rustvulkan.wgpu.WGPUChainedStruct;
import com.rustvulkan.wgpu.WGPUColorTargetState;
import com.rustvulkan.wgpu.WGPUFragmentState;
import com.rustvulkan.wgpu.WGPUMultisampleState;
import com.rustvulkan.wgpu.WGPUPipelineLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUPrimitiveState;
import com.rustvulkan.wgpu.WGPURenderPipelineDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WGPUVertexState;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Crosshair block selection outline: port of {@code native/src/selection_box.rs}.
 * The unit wire cube draws as *fat* lines — each edge becomes a quad extruded
 * ±1 px perpendicular to its projected direction in the vertex stage,
 * reproducing vanilla's {@code glLineWidth(2)} coverage. Black 0.4 alpha,
 * SRC_ALPHA/ONE_MINUS_SRC_ALPHA, depth test LEQUAL, no depth write, matching
 * {@code drawSelectionBox}. Vertices are pulled from a small static storage
 * buffer (72 expanded fat vertices, pos3/other3/side per vertex).
 */
public final class SelectionPipeline implements AutoCloseable {
    private static final int UNIFORM_BYTES = 160;
    private static final int VERTEX_FLOATS = 7;

    private static final String WGSL = """
        struct U {
            mv: mat4x4<f32>,
            proj: mat4x4<f32>,
            color: vec4<f32>,
            viewport: vec2<f32>,
        };
        @group(0) @binding(0) var<uniform> u: U;
        @group(0) @binding(1) var<storage, read> verts: array<f32>;

        @vertex
        fn vs(@builtin(vertex_index) vi: u32) -> @builtin(position) vec4<f32> {
            let b = vi * 7u;
            let pos = vec3<f32>(verts[b], verts[b + 1u], verts[b + 2u]);
            let other = vec3<f32>(verts[b + 3u], verts[b + 4u], verts[b + 5u]);
            let side = verts[b + 6u];
            let a = u.proj * u.mv * vec4<f32>(pos, 1.0);
            let o = u.proj * u.mv * vec4<f32>(other, 1.0);
            // `unit` points from this vertex's endpoint toward the other one,
            // so `-unit` extends the quad 1 px past the endpoint — the edges
            // meeting at a corner overlap into a solid join.
            let dir_px = (o.xy / o.w - a.xy / a.w) * u.viewport * 0.5;
            let unit = dir_px / max(length(dir_px), 1e-6);
            let perp = vec2<f32>(-unit.y, unit.x);
            let off_px = perp * side - unit;
            let off = off_px * (2.0 / u.viewport);
            var clip = vec4<f32>(a.xy + off * a.w, a.z, a.w);
            clip.z = (clip.z + clip.w) * 0.5;
            return clip;
        }

        @fragment
        fn fs() -> @location(0) vec4<f32> {
            return u.color;
        }
        """;

    private static final float[][] CORNERS = {
            {0, 0, 0}, {1, 0, 0}, {0, 0, 1}, {1, 0, 1},
            {0, 1, 0}, {1, 1, 0}, {0, 1, 1}, {1, 1, 1}};
    private static final int[][] EDGES = {
            {0, 1}, {1, 3}, {3, 2}, {2, 0},
            {4, 5}, {5, 7}, {7, 6}, {6, 4},
            {0, 4}, {1, 5}, {3, 7}, {2, 6}};

    private final MemorySegment device;
    private final MemorySegment queue;
    private final Arena arena;
    private final MemorySegment pipeline;
    private final MemorySegment uniformBuffer;
    private final MemorySegment vertexBuffer;
    private final MemorySegment bindGroup;
    private final MemorySegment staging;
    private boolean closed;

    public SelectionPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        this.arena = arena;
        staging = arena.allocate(UNIFORM_BYTES, 16);
        uniformBuffer = buffer(UNIFORM_BYTES, Wgpu.BUFFER_USAGE_UNIFORM, "selection uniforms");

        // The static mesh: per edge four fat vertices (a+1, a-1, b-1, b+1),
        // triangulated (0,1,2),(2,1,3) and expanded for vertex pulling.
        int vertCount = EDGES.length * 6;
        long vertexBytes = (long) vertCount * VERTEX_FLOATS * 4;
        MemorySegment mesh = arena.allocate(vertexBytes, 4);
        int v = 0;
        for (int[] edge : EDGES) {
            float[] a = CORNERS[edge[0]];
            float[] b = CORNERS[edge[1]];
            // (pos, other, side) per the Rust mesh builder.
            float[][] quad = {
                    {a[0], a[1], a[2], b[0], b[1], b[2], 1},
                    {a[0], a[1], a[2], b[0], b[1], b[2], -1},
                    {b[0], b[1], b[2], a[0], a[1], a[2], -1},
                    {b[0], b[1], b[2], a[0], a[1], a[2], 1}};
            int[] order = {0, 1, 2, 2, 1, 3};
            for (int index : order) {
                for (int f = 0; f < VERTEX_FLOATS; f++) {
                    mesh.set(ValueLayout.JAVA_FLOAT, ((long) v * VERTEX_FLOATS + f) * 4, quad[index][f]);
                }
                v++;
            }
        }
        vertexBuffer = buffer(vertexBytes, Wgpu.BUFFER_USAGE_STORAGE, "selection vertices");
        WebGPU.wgpuQueueWriteBuffer(queue, vertexBuffer, 0, mesh, vertexBytes);

        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        WGPUChainedStruct.sType(WGPUShaderSourceWGSL.chain(wgsl), WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        MemorySegment shader = Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor),
                "selection shader");

        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 2).fill((byte) 0);
        for (int i = 0; i < 2; i++) {
            MemorySegment entry = entries.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(entry, i);
            WGPUBindGroupLayoutEntry.visibility(entry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
            WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry), i == 0
                    ? WebGPU.WGPUBufferBindingType_Uniform() : WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        }
        MemorySegment layoutDescriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layoutDescriptor, 2);
        WGPUBindGroupLayoutDescriptor.entries(layoutDescriptor, entries);
        MemorySegment layout = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layoutDescriptor),
                "selection layout");
        MemorySegment layouts = arena.allocate(8);
        layouts.set(ValueLayout.ADDRESS, 0, layout);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 1);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        MemorySegment pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device,
                pipelineLayoutDescriptor), "selection pipeline layout");

        MemorySegment vertex = arena.allocate(WGPUVertexState.layout()).fill((byte) 0);
        WGPUVertexState.module(vertex, shader);
        WGPUVertexState.entryPoint(vertex, Wgpu.stringView(arena, "vs"));
        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, surfaceFormat);
        WGPUColorTargetState.writeMask(target, 0xFL);
        MemorySegment blend = arena.allocate(WGPUBlendState.layout()).fill((byte) 0);
        MemorySegment bc = WGPUBlendState.color(blend);
        WGPUBlendComponent.operation(bc, WebGPU.WGPUBlendOperation_Add());
        WGPUBlendComponent.srcFactor(bc, WebGPU.WGPUBlendFactor_SrcAlpha());
        WGPUBlendComponent.dstFactor(bc, WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
        MemorySegment ba = WGPUBlendState.alpha(blend);
        WGPUBlendComponent.operation(ba, WebGPU.WGPUBlendOperation_Add());
        WGPUBlendComponent.srcFactor(ba, WebGPU.WGPUBlendFactor_One());
        WGPUBlendComponent.dstFactor(ba, WebGPU.WGPUBlendFactor_Zero());
        WGPUColorTargetState.blend(target, blend);
        MemorySegment fragment = arena.allocate(WGPUFragmentState.layout()).fill((byte) 0);
        WGPUFragmentState.module(fragment, shader);
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs"));
        WGPUFragmentState.targetCount(fragment, 1);
        WGPUFragmentState.targets(fragment, target);
        MemorySegment primitive = arena.allocate(WGPUPrimitiveState.layout()).fill((byte) 0);
        WGPUPrimitiveState.topology(primitive, WebGPU.WGPUPrimitiveTopology_TriangleList());
        WGPUPrimitiveState.frontFace(primitive, WebGPU.WGPUFrontFace_CCW());
        WGPUPrimitiveState.cullMode(primitive, WebGPU.WGPUCullMode_None());
        MemorySegment multisample = arena.allocate(WGPUMultisampleState.layout()).fill((byte) 0);
        WGPUMultisampleState.count(multisample, 1);
        WGPUMultisampleState.mask(multisample, -1);
        MemorySegment descriptor = arena.allocate(WGPURenderPipelineDescriptor.layout()).fill((byte) 0);
        WGPURenderPipelineDescriptor.layout(descriptor, pipelineLayout);
        WGPURenderPipelineDescriptor.vertex(descriptor, vertex);
        WGPURenderPipelineDescriptor.primitive(descriptor, primitive);
        WGPURenderPipelineDescriptor.multisample(descriptor, multisample);
        WGPURenderPipelineDescriptor.fragment(descriptor, fragment);
        WGPURenderPipelineDescriptor.depthStencil(descriptor,
                Wgpu.depthOn(arena, WebGPU.WGPUCompareFunction_LessEqual(), false));
        pipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "selection pipeline");

        long bindingStride = WGPUBindGroupEntry.layout().byteSize();
        MemorySegment bindings = arena.allocate(bindingStride * 2).fill((byte) 0);
        MemorySegment uniformBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(uniformBinding, 0);
        WGPUBindGroupEntry.buffer(uniformBinding, uniformBuffer);
        WGPUBindGroupEntry.size(uniformBinding, UNIFORM_BYTES);
        MemorySegment vertexBinding = bindings.asSlice(bindingStride, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(vertexBinding, 1);
        WGPUBindGroupEntry.buffer(vertexBinding, vertexBuffer);
        WGPUBindGroupEntry.size(vertexBinding, vertexBytes);
        MemorySegment bindGroupDescriptor = arena.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupDescriptor.layout(bindGroupDescriptor, layout);
        WGPUBindGroupDescriptor.entryCount(bindGroupDescriptor, 2);
        WGPUBindGroupDescriptor.entries(bindGroupDescriptor, bindings);
        bindGroup = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroupDescriptor), "selection group");
    }

    private MemorySegment buffer(long bytes, long usage, String name) {
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
        WGPUBufferDescriptor.size(descriptor, (bytes + 15) & ~15L);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
    }

    /** Records the box outline into {@code pass}. {@code mv} is the rotation-only
     * camera modelview composed with the box's scale+translation (camera-relative),
     * {@code proj} vanilla's projection — the same pair the entity path uses. */
    public void draw(MemorySegment pass, float[] mv, float[] proj, float viewportW, float viewportH) {
        for (int i = 0; i < 16; i++) {
            staging.set(ValueLayout.JAVA_FLOAT, i * 4L, mv[i]);
            staging.set(ValueLayout.JAVA_FLOAT, 64 + i * 4L, proj[i]);
        }
        staging.set(ValueLayout.JAVA_FLOAT, 128, 0.0f);
        staging.set(ValueLayout.JAVA_FLOAT, 132, 0.0f);
        staging.set(ValueLayout.JAVA_FLOAT, 136, 0.0f);
        staging.set(ValueLayout.JAVA_FLOAT, 140, 0.4f);
        staging.set(ValueLayout.JAVA_FLOAT, 144, viewportW);
        staging.set(ValueLayout.JAVA_FLOAT, 148, viewportH);
        staging.set(ValueLayout.JAVA_FLOAT, 152, 0.0f);
        staging.set(ValueLayout.JAVA_FLOAT, 156, 0.0f);
        WebGPU.wgpuQueueWriteBuffer(queue, uniformBuffer, 0, staging, UNIFORM_BYTES);
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipeline);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, EDGES.length * 6, 1, 0, 0);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        WebGPU.wgpuBindGroupRelease(bindGroup);
        WebGPU.wgpuBufferRelease(vertexBuffer);
        WebGPU.wgpuBufferRelease(uniformBuffer);
    }
}
