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
 * Untextured colored rectangles, one per instance, quads expanded in the
 * vertex shader. Serves both {@code FontRenderer}'s strike/underline lines
 * and the {@code Gui.drawRect}-family semantic hooks: same affine treatment
 * as glyphs since mods position GUI content through the matrix stack.
 *
 * <p>Batching mirrors {@link TextPipeline}: instances accumulate in native
 * staging during a frame; {@link #draw} uploads through a ring slot and
 * records one instanced draw of a sub-range so the frame's op sequencer can
 * interleave rect and glyph runs in emission order.
 */
public final class RectPipeline implements AutoCloseable {
    private static final int INSTANCE_BYTES = 48;
    /** Vanilla's heaviest GUI (F3 line backgrounds, tooltips) fits; mod GUIs grow it. */
    private static final int START_CAPACITY = 1024;
    private static final long MAX_SLOT_BYTES = 128L << 20;

    private static final String WGSL = """
        struct Viewport { size: vec2<f32>, pad: vec2<f32> };
        @group(0) @binding(0) var<uniform> viewport: Viewport;
        struct RectInstance {
            lo: vec2<f32>,
            hi: vec2<f32>,
            color: u32,
            color2: u32,
            aff0: vec2<f32>,
            aff1: vec2<f32>,
            aff2: vec2<f32>,
        };
        struct Rects { items: array<RectInstance> };
        @group(0) @binding(1) var<storage, read> rects: Rects;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) color: vec4<f32>,
        };

        @vertex
        fn vs(@builtin(vertex_index) vertex_index: u32, @builtin(instance_index) instance: u32) -> VOut {
            let corner_map = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let corner = corner_map[vertex_index];
            let r = rects.items[instance];
            let local = vec2<f32>(
                select(r.lo.x, r.hi.x, corner >= 2u),
                select(r.lo.y, r.hi.y, corner == 1u || corner == 2u));
            let pos = r.aff0 * local.x + r.aff1 * local.y + r.aff2;
            var out: VOut;
            out.clip = vec4<f32>(
                pos.x / viewport.size.x * 2.0 - 1.0,
                1.0 - pos.y / viewport.size.y * 2.0,
                0.0, 1.0);
            // Vertical gradient: top corners take color, bottom corners color2;
            // solid rects pass color2 == color. The rasterizer interpolates,
            // matching fixed-function smooth shading exactly.
            let corner_color = select(r.color, r.color2, corner == 1u || corner == 2u);
            out.color = vec4<f32>(
                f32(corner_color & 0xffu) / 255.0,
                f32((corner_color >> 8u) & 0xffu) / 255.0,
                f32((corner_color >> 16u) & 0xffu) / 255.0,
                f32((corner_color >> 24u) & 0xffu) / 255.0);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            return input.color;
        }
        """;

    private final Arena arena;
    private final GpuRingBuffer rectRing;
    private final GpuRingBuffer viewportRing;
    private final MemorySegment shader;
    private final MemorySegment layout;
    private final MemorySegment pipelineLayout;
    private MemorySegment bindGroup;
    private final MemorySegment device;
    private int capacity = START_CAPACITY;
    private final MemorySegment pipeline;
    private final MemorySegment dynamicOffsets;
    private boolean closed;
    private int rectCount;

    public RectPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.arena = arena;
        rectRing = new GpuRingBuffer(device, queue, arena, START_CAPACITY * INSTANCE_BYTES, 3,
                Wgpu.BUFFER_USAGE_STORAGE, "rect instances");
        viewportRing = new GpuRingBuffer(device, queue, arena, 256, 3,
                Wgpu.BUFFER_USAGE_UNIFORM, "rect viewport");

        shader = createShader(device);

        // Layout 0: viewport uniform (dynamic) + rect storage (dynamic).
        MemorySegment entries = arena.allocate(WGPUBindGroupLayoutEntry.layout().byteSize() * 2).fill((byte) 0);
        MemorySegment viewportEntry = entries.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(viewportEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(viewportEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment viewportBuffer = WGPUBindGroupLayoutEntry.buffer(viewportEntry);
        WGPUBufferBindingLayout.type(viewportBuffer, WebGPU.WGPUBufferBindingType_Uniform());
        WGPUBufferBindingLayout.hasDynamicOffset(viewportBuffer, 1);
        MemorySegment rectEntry = entries.asSlice(WGPUBindGroupLayoutEntry.layout().byteSize(),
                WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(rectEntry, 1);
        WGPUBindGroupLayoutEntry.visibility(rectEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment rectBuffer = WGPUBindGroupLayoutEntry.buffer(rectEntry);
        WGPUBufferBindingLayout.type(rectBuffer, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        WGPUBufferBindingLayout.hasDynamicOffset(rectBuffer, 1);
        MemorySegment layoutDescriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layoutDescriptor, 2);
        WGPUBindGroupLayoutDescriptor.entries(layoutDescriptor, entries);
        layout = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layoutDescriptor), "rect layout");

        MemorySegment layouts = arena.allocate(8);
        layouts.set(ValueLayout.ADDRESS, 0, layout);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 1);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "rect pipeline layout");

        bindGroup = createGroup0();

        MemorySegment vertex = arena.allocate(WGPUVertexState.layout()).fill((byte) 0);
        WGPUVertexState.module(vertex, shader);
        WGPUVertexState.entryPoint(vertex, Wgpu.stringView(arena, "vs"));
        WGPUVertexState.bufferCount(vertex, 0);

        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, surfaceFormat);
        WGPUColorTargetState.writeMask(target, 0xFL);
        MemorySegment blend = arena.allocate(WGPUBlendState.layout()).fill((byte) 0);
        MemorySegment blendColor = WGPUBlendState.color(blend);
        WGPUBlendComponent.operation(blendColor, WebGPU.WGPUBlendOperation_Add());
        WGPUBlendComponent.srcFactor(blendColor, WebGPU.WGPUBlendFactor_SrcAlpha());
        WGPUBlendComponent.dstFactor(blendColor, WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
        MemorySegment blendAlpha = WGPUBlendState.alpha(blend);
        WGPUBlendComponent.operation(blendAlpha, WebGPU.WGPUBlendOperation_Add());
        WGPUBlendComponent.srcFactor(blendAlpha, WebGPU.WGPUBlendFactor_One());
        WGPUBlendComponent.dstFactor(blendAlpha, WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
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
        WGPURenderPipelineDescriptor.depthStencil(descriptor, Wgpu.depthOff(arena));
        pipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "rect pipeline");
        dynamicOffsets = arena.allocate(8, 4);
    }

    private MemorySegment createShader(MemorySegment device) {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "rect shader");
    }

    private MemorySegment createGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = scratch.allocate(bindStride * 2).fill((byte) 0);
            MemorySegment viewportBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(viewportBinding, 0);
            WGPUBindGroupEntry.buffer(viewportBinding, viewportRing.buffer());
            WGPUBindGroupEntry.offset(viewportBinding, 0);
            WGPUBindGroupEntry.size(viewportBinding, 16);
            MemorySegment rectBinding = bindings.asSlice(bindStride, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(rectBinding, 1);
            WGPUBindGroupEntry.buffer(rectBinding, rectRing.buffer());
            WGPUBindGroupEntry.offset(rectBinding, 0);
            WGPUBindGroupEntry.size(rectBinding, rectRing.slotBytes());
            MemorySegment bindGroupDescriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(bindGroupDescriptor, layout);
            WGPUBindGroupDescriptor.entryCount(bindGroupDescriptor, 2);
            WGPUBindGroupDescriptor.entries(bindGroupDescriptor, bindings);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroupDescriptor), "rect bind group");
        }
    }

    /** Doubles the per-frame batch when a frame fills it (bounded by the
     * binding limit); staged instances survive and the bind group is rebuilt. */
    private boolean grow() {
        int next = capacity * 2;
        if (!rectRing.ensure((long) next * INSTANCE_BYTES, MAX_SLOT_BYTES)) {
            return false;
        }
        capacity = next;
        WebGPU.wgpuBindGroupRelease(bindGroup);
        bindGroup = createGroup0();
        return true;
    }

    public void beginFrame() {
        rectCount = 0;
    }

    /** Queues one rectangle in the same coordinate space and affine convention
     * as {@link TextPipeline#glyph}. Colors pack r in bits 0..7 through a in
     * bits 24..31; {@code rgba2} is the bottom-edge color for gradients and
     * equals {@code rgba} for solid rects. */
    public void rect(float x0, float y0, float x1, float y1, int rgba, int rgba2,
            float a0, float a1, float a2, float a3, float a4, float a5) {
        if (rectCount >= capacity && !grow()) {
            return;
        }
        long at = (long) rectCount * INSTANCE_BYTES;
        MemorySegment staging = rectRing.staging();
        staging.set(ValueLayout.JAVA_FLOAT, at, x0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 4, y0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 8, x1);
        staging.set(ValueLayout.JAVA_FLOAT, at + 12, y1);
        staging.set(ValueLayout.JAVA_INT, at + 16, rgba);
        staging.set(ValueLayout.JAVA_INT, at + 20, rgba2);
        staging.set(ValueLayout.JAVA_FLOAT, at + 24, a0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 28, a1);
        staging.set(ValueLayout.JAVA_FLOAT, at + 32, a2);
        staging.set(ValueLayout.JAVA_FLOAT, at + 36, a3);
        staging.set(ValueLayout.JAVA_FLOAT, at + 40, a4);
        staging.set(ValueLayout.JAVA_FLOAT, at + 44, a5);
        rectCount++;
    }

    public int rectCount() {
        return rectCount;
    }

    /** Uploads the batch and the viewport, returning the ring base offsets in
     * {@code offsetsOut} (viewport at 0, rects at 1) for the op sequencer.
     * Uploads once per frame even when several sub-range draws follow. */
    public long upload(float width, float height) {
        MemorySegment viewportStaging = viewportRing.staging();
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 0, width);
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 4, height);
        long viewportOffset = viewportRing.uploadNext(16);
        long rectOffset = rectRing.uploadNext((long) rectCount * INSTANCE_BYTES);
        return viewportOffset << 32 | (rectOffset & 0xffffffffL);
    }

    /** Records one instanced draw of {@code count} rects starting at
     * {@code firstInstance}. {@code packed} is {@link #upload}'s return. Must
     * be called inside the render pass. */
    public void draw(MemorySegment pass, long packed, int firstInstance, int count) {
        if (count == 0) {
            return;
        }
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipeline);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) (packed >>> 32));
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) packed);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup, 2, dynamicOffsets);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 6, count, 0, firstInstance);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        WebGPU.wgpuRenderPipelineRelease(pipeline);
        WebGPU.wgpuBindGroupRelease(bindGroup);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout);
        WebGPU.wgpuShaderModuleRelease(shader);
        viewportRing.close();
        rectRing.close();
    }
}
