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
import com.rustvulkan.wgpu.WGPUChainedStruct;
import com.rustvulkan.wgpu.WGPUColorTargetState;
import com.rustvulkan.wgpu.WGPUFragmentState;
import com.rustvulkan.wgpu.WGPUMultisampleState;
import com.rustvulkan.wgpu.WGPUPipelineLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUPrimitiveState;
import com.rustvulkan.wgpu.WGPURenderPipelineDescriptor;
import com.rustvulkan.wgpu.WGPUSamplerBindingLayout;
import com.rustvulkan.wgpu.WGPUSamplerDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WGPUTextureBindingLayout;
import com.rustvulkan.wgpu.WGPUVertexState;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.HashMap;
import java.util.Map;

/**
 * Textured rectangles ({@code Gui.drawTexturedModalRect} family): one rect per
 * instance carrying position, UVs and the modulating color. Per-texture bind
 * groups are cached against the GL texture id; the op stream's textured runs
 * carry the id and bind it at replay.
 */
public final class TexturedRectPipeline implements AutoCloseable {
    private static final int INSTANCE_BYTES = 64;
    /** Vanilla GUI textured rects fit; mod GUIs grow the batch on demand. */
    private static final int START_CAPACITY = 1024;
    private static final long MAX_SLOT_BYTES = 128L << 20;

    private static final String WGSL = """
        struct Viewport { size: vec2<f32>, pad: vec2<f32> };
        @group(0) @binding(0) var<uniform> viewport: Viewport;
        struct TexRect {
            lo: vec2<f32>,
            hi: vec2<f32>,
            uv_lo: vec2<f32>,
            uv_hi: vec2<f32>,
            color: u32,
            pad: u32,
            aff0: vec2<f32>,
            aff1: vec2<f32>,
            aff2: vec2<f32>,
        };
        struct Rects { items: array<TexRect> };
        @group(0) @binding(1) var<storage, read> rects: Rects;
        @group(1) @binding(0) var tex: texture_2d<f32>;
        @group(1) @binding(1) var tex_sam: sampler;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) color: vec4<f32>,
        };

        @vertex
        fn vs(@builtin(vertex_index) vertex_index: u32, @builtin(instance_index) instance: u32) -> VOut {
            let corner_map = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let corner = corner_map[vertex_index];
            let r = rects.items[instance];
            let right_side = corner >= 2u;
            let bottom = corner == 1u || corner == 2u;
            let local = vec2<f32>(
                select(r.lo.x, r.hi.x, right_side),
                select(r.lo.y, r.hi.y, bottom));
            let pos = r.aff0 * local.x + r.aff1 * local.y + r.aff2;
            var out: VOut;
            out.clip = vec4<f32>(
                pos.x / viewport.size.x * 2.0 - 1.0,
                1.0 - pos.y / viewport.size.y * 2.0,
                0.0, 1.0);
            out.uv = vec2<f32>(
                select(r.uv_lo.x, r.uv_hi.x, right_side),
                select(r.uv_lo.y, r.uv_hi.y, bottom));
            out.color = vec4<f32>(
                f32(r.color & 0xffu) / 255.0,
                f32((r.color >> 8u) & 0xffu) / 255.0,
                f32((r.color >> 16u) & 0xffu) / 255.0,
                f32((r.color >> 24u) & 0xffu) / 255.0);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            return textureSample(tex, tex_sam, input.uv) * input.color;
        }
        """;

    private final MemorySegment device;
    private final Arena arena;
    private final GpuRingBuffer rectRing;
    private final GpuRingBuffer viewportRing;
    private final MemorySegment shader;
    private final MemorySegment layout0;
    private final MemorySegment layout1;
    private final MemorySegment pipelineLayout;
    private MemorySegment bindGroup0;
    private int capacity = START_CAPACITY;
    private final MemorySegment sampler;
    private final MemorySegment pipeline;
    private final MemorySegment dynamicOffsets;
    private final Map<Integer, MemorySegment> bindGroups = new HashMap<>();
    private boolean closed;
    private int rectCount;

    public TexturedRectPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.arena = arena;
        rectRing = new GpuRingBuffer(device, queue, arena, START_CAPACITY * INSTANCE_BYTES, 3,
                Wgpu.BUFFER_USAGE_STORAGE, "texrect instances");
        viewportRing = new GpuRingBuffer(device, queue, arena, 256, 3,
                Wgpu.BUFFER_USAGE_UNIFORM, "texrect viewport");

        shader = createShader();

        // Group 0: viewport uniform + rect storage, both dynamically offset.
        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 2).fill((byte) 0);
        MemorySegment viewportEntry = entries.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(viewportEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(viewportEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment viewportBuffer = WGPUBindGroupLayoutEntry.buffer(viewportEntry);
        WGPUBufferBindingLayout.type(viewportBuffer, WebGPU.WGPUBufferBindingType_Uniform());
        WGPUBufferBindingLayout.hasDynamicOffset(viewportBuffer, 1);
        MemorySegment rectEntry = entries.asSlice(entryStride, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(rectEntry, 1);
        WGPUBindGroupLayoutEntry.visibility(rectEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment rectBuffer = WGPUBindGroupLayoutEntry.buffer(rectEntry);
        WGPUBufferBindingLayout.type(rectBuffer, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        WGPUBufferBindingLayout.hasDynamicOffset(rectBuffer, 1);
        MemorySegment layout0Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout0Descriptor, 2);
        WGPUBindGroupLayoutDescriptor.entries(layout0Descriptor, entries);
        layout0 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout0Descriptor), "texrect layout0");

        // Group 1: texture + sampler, per-texture bind groups cached on demand.
        MemorySegment entries1 = arena.allocate(entryStride * 2).fill((byte) 0);
        MemorySegment textureEntry = entries1.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(textureEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(textureEntry, Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment textureLayout = WGPUBindGroupLayoutEntry.texture(textureEntry);
        WGPUTextureBindingLayout.sampleType(textureLayout, WebGPU.WGPUTextureSampleType_Float());
        WGPUTextureBindingLayout.viewDimension(textureLayout, WebGPU.WGPUTextureViewDimension_2D());
        MemorySegment samplerEntry = entries1.asSlice(entryStride, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(samplerEntry, 1);
        WGPUBindGroupLayoutEntry.visibility(samplerEntry, Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment samplerLayout = WGPUBindGroupLayoutEntry.sampler(samplerEntry);
        WGPUSamplerBindingLayout.type(samplerLayout, WebGPU.WGPUSamplerBindingType_Filtering());
        MemorySegment layout1Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout1Descriptor, 2);
        WGPUBindGroupLayoutDescriptor.entries(layout1Descriptor, entries1);
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "texrect layout1");

        MemorySegment layouts = arena.allocate(16);
        layouts.set(ValueLayout.ADDRESS, 0, layout0);
        layouts.set(ValueLayout.ADDRESS, 8, layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "texrect pipeline layout");

        bindGroup0 = createGroup0();

        // GUI textures are nearest-filtered in vanilla unless a mod opts into blur.
        MemorySegment samplerDescriptor = arena.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
        WGPUSamplerDescriptor.addressModeU(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.addressModeV(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.addressModeW(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.magFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.minFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.mipmapFilter(samplerDescriptor, WebGPU.WGPUMipmapFilterMode_Nearest());
        WGPUSamplerDescriptor.lodMinClamp(samplerDescriptor, 0);
        WGPUSamplerDescriptor.lodMaxClamp(samplerDescriptor, 0);
        WGPUSamplerDescriptor.maxAnisotropy(samplerDescriptor, (short) 1);
        sampler = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, samplerDescriptor), "texrect sampler");

        // Pipeline: alpha blending like the other GUI primitives.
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
        pipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "texrect pipeline");
        dynamicOffsets = arena.allocate(8, 4);
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "texrect shader");
    }

    /** The bind group for one texture view, created on first use. Group 1's
     * contents are static per texture, so the cache lasts the texture's life —
     * callers drop it through {@link #forget(int)} when pixels are re-uploaded
     * (the view identity stays, so this is only needed on destroy). */
    public MemorySegment bindGroupFor(int glId, MemorySegment view) {
        MemorySegment existing = bindGroups.get(glId);
        if (existing != null) {
            return existing;
        }
        long bindStride = WGPUBindGroupEntry.layout().byteSize();
        MemorySegment bindings = arena.allocate(bindStride * 2).fill((byte) 0);
        MemorySegment textureBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(textureBinding, 0);
        WGPUBindGroupEntry.textureView(textureBinding, view);
        MemorySegment samplerBinding = bindings.asSlice(bindStride, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(samplerBinding, 1);
        WGPUBindGroupEntry.sampler(samplerBinding, sampler);
        MemorySegment descriptor = arena.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupDescriptor.layout(descriptor, layout1);
        WGPUBindGroupDescriptor.entryCount(descriptor, 2);
        WGPUBindGroupDescriptor.entries(descriptor, bindings);
        MemorySegment created = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "texrect tex group");
        bindGroups.put(glId, created);
        return created;
    }

    /** Drops a cached bind group (texture destroyed/re-created). */
    public void forget(int glId) {
        MemorySegment group = bindGroups.remove(glId);
        if (group != null) {
            WebGPU.wgpuBindGroupRelease(group);
        }
    }

    private MemorySegment createGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            // Static group 0 binding.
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
            MemorySegment bindGroup0Descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(bindGroup0Descriptor, layout0);
            WGPUBindGroupDescriptor.entryCount(bindGroup0Descriptor, 2);
            WGPUBindGroupDescriptor.entries(bindGroup0Descriptor, bindings);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroup0Descriptor), "texrect group0");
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
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        bindGroup0 = createGroup0();
        return true;
    }

    public void beginFrame() {
        rectCount = 0;
    }

    /** Queues one textured rect. Colors pack r in bits 0..7 through a in bits
     * 24..31; UVs are normalized texture coordinates. */
    public void rect(float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1, int rgba,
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
        staging.set(ValueLayout.JAVA_FLOAT, at + 16, u0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 20, v0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 24, u1);
        staging.set(ValueLayout.JAVA_FLOAT, at + 28, v1);
        staging.set(ValueLayout.JAVA_INT, at + 32, rgba);
        staging.set(ValueLayout.JAVA_INT, at + 36, 0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 40, a0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 44, a1);
        staging.set(ValueLayout.JAVA_FLOAT, at + 48, a2);
        staging.set(ValueLayout.JAVA_FLOAT, at + 52, a3);
        staging.set(ValueLayout.JAVA_FLOAT, at + 56, a4);
        staging.set(ValueLayout.JAVA_FLOAT, at + 60, a5);
        rectCount++;
    }

    public int rectCount() {
        return rectCount;
    }

    public long upload(float width, float height) {
        MemorySegment viewportStaging = viewportRing.staging();
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 0, width);
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 4, height);
        long viewportOffset = viewportRing.uploadNext(16);
        long rectOffset = rectRing.uploadNext((long) rectCount * INSTANCE_BYTES);
        return viewportOffset << 32 | (rectOffset & 0xffffffffL);
    }

    /** Records one instanced draw of a textured run bound to {@code group1}. */
    public void draw(MemorySegment pass, long packed, MemorySegment group1, int firstInstance, int count) {
        if (count == 0) {
            return;
        }
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipeline);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) (packed >>> 32));
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) packed);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup0, 2, dynamicOffsets);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, group1, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 6, count, 0, firstInstance);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (MemorySegment group : bindGroups.values()) {
            WebGPU.wgpuBindGroupRelease(group);
        }
        bindGroups.clear();
        WebGPU.wgpuRenderPipelineRelease(pipeline);
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout0);
        WebGPU.wgpuBindGroupLayoutRelease(layout1);
        WebGPU.wgpuShaderModuleRelease(shader);
        WebGPU.wgpuSamplerRelease(sampler);
        viewportRing.close();
        rectRing.close();
    }
}
