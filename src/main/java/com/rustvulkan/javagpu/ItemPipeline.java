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
import com.rustvulkan.wgpu.WGPUDepthStencilState;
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
 * Item quads ({@code RenderItem} in GUI scope): arbitrary planar quads in
 * model space — flat sprite items are single quads, blocks are six rotated
 * faces. Vertices land in a raw-float storage buffer (pos3 uv2 normal3, the
 * stride-32 {@code ItemModels.convert} layout); one instance per quad carries
 * the two screen-space transform rows, the modulating color and the vertex
 * offset. The transform rows are the full 3D modelview rows for x' and y' —
 * item rotations mix z into both, and the orthographic GUI projection is
 * axis-aligned, so depth can drop (painter's emission order layers elements).
 */
public final class ItemPipeline implements AutoCloseable {
    /** Vanilla's busiest item screen (creative inventory, ~60 items at up to six
     * quads plus tab icons) fits; mod screens (HEI) grow the batch on demand. */
    private static final int START_QUADS = 4096;
    private static final long MAX_SLOT_BYTES = 128L << 20;
    private static final int QUAD_INSTANCE_BYTES = 64;
    /** 8 floats per vertex, 4 per quad. */
    private static final int QUAD_VERTEX_FLOATS = 32;

    private static final String WGSL = """
        struct Viewport { size: vec2<f32>, pad: vec2<f32> };
        @group(0) @binding(0) var<uniform> viewport: Viewport;
        struct Quad {
            rx: vec4<f32>,
            ry: vec4<f32>,
            rz: vec4<f32>,
            color: u32,
            basev: u32,
            flags: u32,
            pad: u32,
        };
        struct Quads { items: array<Quad> };
        @group(0) @binding(1) var<storage, read> quads: Quads;
        struct Vertices { items: array<f32> };
        @group(0) @binding(2) var<storage, read> verts: Vertices;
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
            let q = quads.items[instance];
            let corner = corner_map[vertex_index];
            let base = (q.basev + corner) * 8u;
            let local = vec3<f32>(verts.items[base], verts.items[base + 1u], verts.items[base + 2u]);
            let sx = dot(q.rx.xyz, local) + q.rx.w;
            let sy = dot(q.ry.xyz, local) + q.ry.w;
            let sz = dot(q.rz.xyz, local) + q.rz.w;
            // Depth ordering inside one item is all the depth buffer is for:
            // eye-space z grows toward the viewer, so closer faces must map to
            // smaller depth values. The exact ortho replication is unnecessary —
            // items share a transform per draw and never overlap other items in
            // practice — so a small monotonic affine keeps every face's depth
            // near 0.5 and inside the clip range regardless of the GUI's z setup.
            let depth = clamp(0.5 - sz * 0.00001, 0.0, 1.0);
            var out: VOut;
            out.clip = vec4<f32>(
                sx / viewport.size.x * 2.0 - 1.0,
                1.0 - sy / viewport.size.y * 2.0,
                depth, 1.0);
            out.uv = vec2<f32>(verts.items[base + 3u], verts.items[base + 4u]);
            var shade = 1.0;
            if ((q.flags & 1u) != 0u) {
                // Vanilla's GUI two-light diffuse: ambient 0.4 plus
                // 0.6·max(0, n·l) per light, directions in eye space (what
                // enableGUIStandardItemLighting's -30°Y/165°X compose to).
                // The rotation rows of the item transform carry the normal
                // into eye space; sign/uniform-scale factors wash out in the
                // normalize, matching enableRescaleNormal.
                let nm = vec3<f32>(verts.items[base + 5u], verts.items[base + 6u], verts.items[base + 7u]);
                let ne = normalize(vec3<f32>(dot(q.rx.xyz, nm), dot(q.ry.xyz, nm), dot(q.rz.xyz, nm)));
                shade = 0.4
                    + 0.6 * max(0.0, dot(ne, vec3<f32>(-0.23791, -0.63443, 0.73545)))
                    + 0.6 * max(0.0, dot(ne, vec3<f32>(0.02867, -0.92737, -0.37303)));
            }
            out.color = vec4<f32>(
                f32(q.color & 0xffu) / 255.0 * shade,
                f32((q.color >> 8u) & 0xffu) / 255.0 * shade,
                f32((q.color >> 16u) & 0xffu) / 255.0 * shade,
                f32((q.color >> 24u) & 0xffu) / 255.0);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            return textureSample(tex, tex_sam, input.uv) * input.color;
        }
        """;

    private final MemorySegment device;
    private final Arena arena;
    private final GpuRingBuffer instanceRing;
    private final GpuRingBuffer vertexRing;
    private final GpuRingBuffer viewportRing;
    private final MemorySegment shader;
    private final MemorySegment layout0;
    private final MemorySegment layout1;
    private final MemorySegment pipelineLayout;
    private MemorySegment bindGroup0;
    private MemorySegment layout0Ref;
    private int capacity = START_QUADS;
    private final MemorySegment sampler;
    private final MemorySegment pipeline;
    private final MemorySegment dynamicOffsets;
    private final Map<Integer, MemorySegment> bindGroups = new HashMap<>();
    private boolean closed;
    private int quadCount;

    public ItemPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.arena = arena;
        instanceRing = new GpuRingBuffer(device, queue, arena, START_QUADS * QUAD_INSTANCE_BYTES, 3,
                Wgpu.BUFFER_USAGE_STORAGE, "item instances");
        vertexRing = new GpuRingBuffer(device, queue, arena, START_QUADS * QUAD_VERTEX_FLOATS * 4, 3,
                Wgpu.BUFFER_USAGE_STORAGE, "item vertices");
        viewportRing = new GpuRingBuffer(device, queue, arena, 256, 3,
                Wgpu.BUFFER_USAGE_UNIFORM, "item viewport");

        shader = createShader();

        // Group 0: viewport uniform + instance/vertex storage, dynamically offset.
        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 3).fill((byte) 0);
        MemorySegment viewportEntry = entries.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(viewportEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(viewportEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment viewportBuffer = WGPUBindGroupLayoutEntry.buffer(viewportEntry);
        WGPUBufferBindingLayout.type(viewportBuffer, WebGPU.WGPUBufferBindingType_Uniform());
        WGPUBufferBindingLayout.hasDynamicOffset(viewportBuffer, 1);
        for (int i = 1; i <= 2; i++) {
            MemorySegment storageEntry = entries.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(storageEntry, i);
            WGPUBindGroupLayoutEntry.visibility(storageEntry, Wgpu.SHADER_STAGE_VERTEX);
            MemorySegment storageBuffer = WGPUBindGroupLayoutEntry.buffer(storageEntry);
            WGPUBufferBindingLayout.type(storageBuffer, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
            WGPUBufferBindingLayout.hasDynamicOffset(storageBuffer, 1);
        }
        MemorySegment layout0Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout0Descriptor, 3);
        WGPUBindGroupLayoutDescriptor.entries(layout0Descriptor, entries);
        layout0 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout0Descriptor), "item layout0");

        // Group 1: texture + sampler — same shape as the textured-rect pipeline.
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
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "item layout1");

        MemorySegment layouts = arena.allocate(16);
        layouts.set(ValueLayout.ADDRESS, 0, layout0);
        layouts.set(ValueLayout.ADDRESS, 8, layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "item pipeline layout");

        layout0Ref = layout0;
        bindGroup0 = createBindGroup0();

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
        sampler = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, samplerDescriptor), "item sampler");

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
        WGPUPrimitiveState.cullMode(primitive, WebGPU.WGPUCullMode_Back());

        MemorySegment multisample = arena.allocate(WGPUMultisampleState.layout()).fill((byte) 0);
        WGPUMultisampleState.count(multisample, 1);
        WGPUMultisampleState.mask(multisample, -1);

        // Item faces depth-test against each other exactly like vanilla's
        // depth-buffered item rendering: writes on, LEQUAL compare. Stencil
        // is zeroed — zero masks disable it.
        MemorySegment depthStencil = arena.allocate(WGPUDepthStencilState.layout()).fill((byte) 0);
        WGPUDepthStencilState.format(depthStencil, WebGPU.WGPUTextureFormat_Depth32Float());
        WGPUDepthStencilState.depthWriteEnabled(depthStencil, 1);
        WGPUDepthStencilState.depthCompare(depthStencil, WebGPU.WGPUCompareFunction_LessEqual());
        Wgpu.stencilDefaults(WGPUDepthStencilState.stencilFront(depthStencil));
        Wgpu.stencilDefaults(WGPUDepthStencilState.stencilBack(depthStencil));

        MemorySegment descriptor = arena.allocate(WGPURenderPipelineDescriptor.layout()).fill((byte) 0);
        WGPURenderPipelineDescriptor.layout(descriptor, pipelineLayout);
        WGPURenderPipelineDescriptor.vertex(descriptor, vertex);
        WGPURenderPipelineDescriptor.primitive(descriptor, primitive);
        WGPURenderPipelineDescriptor.multisample(descriptor, multisample);
        WGPURenderPipelineDescriptor.fragment(descriptor, fragment);
        WGPURenderPipelineDescriptor.depthStencil(descriptor, depthStencil);
        pipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "item pipeline");
        dynamicOffsets = arena.allocate(12, 4);
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "item shader");
    }

    /** Same cache shape as the textured-rect pipeline: one bind group per
     * texture view; the shared texture objects live in {@code JavaTextures}. */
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
        MemorySegment created = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "item tex group");
        bindGroups.put(glId, created);
        return created;
    }

    public void forget(int glId) {
        MemorySegment group = bindGroups.remove(glId);
        if (group != null) {
            WebGPU.wgpuBindGroupRelease(group);
        }
    }

    public void beginFrame() {
        quadCount = 0;
    }

    private MemorySegment createBindGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = scratch.allocate(bindStride * 3).fill((byte) 0);
            MemorySegment viewportBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(viewportBinding, 0);
            WGPUBindGroupEntry.buffer(viewportBinding, viewportRing.buffer());
            WGPUBindGroupEntry.offset(viewportBinding, 0);
            WGPUBindGroupEntry.size(viewportBinding, 16);
            MemorySegment instanceBinding = bindings.asSlice(bindStride, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(instanceBinding, 1);
            WGPUBindGroupEntry.buffer(instanceBinding, instanceRing.buffer());
            WGPUBindGroupEntry.offset(instanceBinding, 0);
            WGPUBindGroupEntry.size(instanceBinding, instanceRing.slotBytes());
            MemorySegment vertexBinding = bindings.asSlice(bindStride * 2, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(vertexBinding, 2);
            WGPUBindGroupEntry.buffer(vertexBinding, vertexRing.buffer());
            WGPUBindGroupEntry.offset(vertexBinding, 0);
            WGPUBindGroupEntry.size(vertexBinding, vertexRing.slotBytes());
            MemorySegment bindGroup0Descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(bindGroup0Descriptor, layout0Ref);
            WGPUBindGroupDescriptor.entryCount(bindGroup0Descriptor, 3);
            WGPUBindGroupDescriptor.entries(bindGroup0Descriptor, bindings);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroup0Descriptor), "item group0");
        }
    }

    /** Doubles the per-frame batch when a frame fills it (bounded by the
     * binding limit); the staged quads survive and the bind group is rebuilt. */
    private boolean grow() {
        int next = capacity * 2;
        if (!instanceRing.ensure((long) next * QUAD_INSTANCE_BYTES, MAX_SLOT_BYTES)
                || !vertexRing.ensure((long) next * QUAD_VERTEX_FLOATS * 4, MAX_SLOT_BYTES)) {
            return false;
        }
        capacity = next;
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        bindGroup0 = createBindGroup0();
        return true;
    }

    public int quadCount() {
        return quadCount;
    }

    /** Queues one baked quad: {@code converted32} is the stride-32
     * {@code ItemModels.convert} output (pos3 uv2 normal3 per vertex); the
     * transform rows map model space to screen x/y — x' = rx·(x,y,z,1),
     * y' = ry·(x,y,z,1). {@code rgba} packs r in bits 0..7. {@code lit} is
     * the GL_LIGHTING state at emission: gui3d items shade directionally,
     * flat items stay unlit exactly like vanilla. */
    public void quad(float[] converted32, float[] rx, float[] ry, float[] rz, int rgba, boolean lit) {
        if (quadCount >= capacity && !grow()) {
            return;
        }
        long instanceAt = (long) quadCount * QUAD_INSTANCE_BYTES;
        MemorySegment instances = instanceRing.staging();
        for (int i = 0; i < 4; i++) {
            instances.set(ValueLayout.JAVA_FLOAT, instanceAt + i * 4L, rx[i]);
            instances.set(ValueLayout.JAVA_FLOAT, instanceAt + 16 + i * 4L, ry[i]);
            instances.set(ValueLayout.JAVA_FLOAT, instanceAt + 32 + i * 4L, rz[i]);
        }
        instances.set(ValueLayout.JAVA_INT, instanceAt + 48, rgba);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 52, quadCount * 4);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 56, lit ? 1 : 0);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 60, 0);
        long vertexAt = (long) quadCount * QUAD_VERTEX_FLOATS * 4;
        MemorySegment vertices = vertexRing.staging();
        MemorySegment.copy(converted32, 0, vertices, ValueLayout.JAVA_FLOAT, vertexAt, QUAD_VERTEX_FLOATS);
        quadCount++;
    }

    /** Uploads the frame's batch; returns the viewport/instance/vertex ring
     * offsets for the draw's dynamic bind offsets. */
    public long[] upload(float width, float height) {
        MemorySegment viewportStaging = viewportRing.staging();
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 0, width);
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 4, height);
        long viewportOffset = viewportRing.uploadNext(16);
        long instanceOffset = instanceRing.uploadNext((long) quadCount * QUAD_INSTANCE_BYTES);
        long vertexOffset = vertexRing.uploadNext((long) quadCount * QUAD_VERTEX_FLOATS * 4);
        return new long[] { viewportOffset, instanceOffset, vertexOffset };
    }

    public void draw(MemorySegment pass, long[] offsets, MemorySegment group1, int firstQuad, int count) {
        if (count == 0) {
            return;
        }
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipeline);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) offsets[0]);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) offsets[1]);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 8, (int) offsets[2]);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup0, 3, dynamicOffsets);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, group1, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 6, count, 0, firstQuad);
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
        vertexRing.close();
        instanceRing.close();
    }
}
