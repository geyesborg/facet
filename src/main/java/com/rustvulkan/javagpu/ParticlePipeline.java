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
 * World-space particles: CPU-expanded billboard triangles (vanilla's
 * {@code Particle.renderParticle} corners, computed in {@code JavaParticles})
 * streamed through one ring buffer. Per-vertex layout pos3 uv2 rgba4 lm2 —
 * the same 44 bytes the Rust renderer's generated mesh carried. Lighting is
 * the lightmap texture lookup vanilla's fixed pipeline applied, no
 * directional lights; fog and alpha test match the entity shader. Depth is
 * tested but not written, blending always on — vanilla's particle state.
 */
public final class ParticlePipeline implements AutoCloseable {
    private static final int VERTEX_FLOATS = 11;
    private static final int START_VERTICES = 1 << 15;
    private static final long MAX_SLOT_BYTES = 32L << 20;
    private static final int CAMERA_BYTES = 160;
    private static final int CAMERA_SLOT = 256;

    private static final String WGSL = """
        struct Camera {
            mv: mat4x4<f32>,
            proj: mat4x4<f32>,
            fog: vec4<f32>,
            fog_color: vec4<f32>,
        };
        @group(0) @binding(0) var<uniform> cam: Camera;
        struct Vertices { items: array<f32> };
        @group(0) @binding(1) var<storage, read> verts: Vertices;
        @group(1) @binding(0) var tex: texture_2d<f32>;
        @group(1) @binding(1) var tex_sam: sampler;
        @group(1) @binding(2) var light: texture_2d<f32>;
        @group(1) @binding(3) var light_sam: sampler;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) color: vec4<f32>,
            @location(2) lit: vec3<f32>,
            @location(3) fog_dist: f32,
        };

        @vertex
        fn vs(@builtin(vertex_index) vi: u32) -> VOut {
            let base = vi * 11u;
            let pos = vec3<f32>(verts.items[base], verts.items[base + 1u], verts.items[base + 2u]);
            let eye4 = cam.mv * vec4<f32>(pos, 1.0);
            var out: VOut;
            out.clip = cam.proj * eye4;
            // GL NDC z is [-w, w]; wgpu's is [0, w].
            out.clip.z = (out.clip.z + out.clip.w) * 0.5;
            out.uv = vec2<f32>(verts.items[base + 3u], verts.items[base + 4u]);
            out.color = vec4<f32>(verts.items[base + 5u], verts.items[base + 6u],
                    verts.items[base + 7u], verts.items[base + 8u]);
            let lm = vec2<f32>(verts.items[base + 9u], verts.items[base + 10u]);
            out.lit = textureSampleLevel(light, light_sam, (lm + vec2<f32>(8.0)) / 256.0, 0.0).rgb;
            out.fog_dist = select(abs(eye4.z), length(eye4.xyz), cam.fog_color.a > 0.5);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            var c = input.color * textureSample(tex, tex_sam, input.uv);
            if c.a < 0.1 {
                discard;
            }
            var rgb = c.rgb * input.lit;
            let mode = u32(cam.fog.w);
            if mode != 0u {
                var f = 1.0;
                if (mode == 1u) {
                    f = (cam.fog.y - input.fog_dist) / max(cam.fog.y - cam.fog.x, 0.0001);
                } else if (mode == 2u) {
                    f = exp(-cam.fog.z * input.fog_dist);
                } else {
                    let k = cam.fog.z * input.fog_dist;
                    f = exp(-k * k);
                }
                rgb = mix(cam.fog_color.rgb, rgb, clamp(f, 0.0, 1.0));
            }
            return vec4<f32>(rgb, c.a);
        }
        """;

    private final MemorySegment device;
    private final MemorySegment queue;
    private final Arena arena;
    private final MemorySegment layout0;
    private final MemorySegment layout1;
    private final MemorySegment pipeline;
    private final MemorySegment sampler;
    private final MemorySegment lightSampler;
    private final GpuRingBuffer ring;
    private final MemorySegment dynamicOffsets;
    private MemorySegment bindGroup0;
    private final Map<Integer, MemorySegment> bindGroups = new HashMap<>();

    private int vertexCount;
    private long totalDrawn;
    private int[] runTexture = new int[256];
    private int[] runStart = new int[256];
    private int runCount;
    private int overflowed;

    public ParticlePipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this(device, queue, arena, surfaceFormat, false);
    }

    /** {@code crack} switches the draw state to vanilla's dig-crack overlay:
     * multiply blend (DST_COLOR/SRC_COLOR), back-face culling, depth writes
     * and Forge's polygon offset (-1 factor, -10 units) as wgpu depth bias.
     * {@code repeat} switches the texture sampler to REPEAT addressing —
     * weather streak UVs scroll far outside 0..1. */
    private final boolean crack;
    private final boolean repeat;

    public ParticlePipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat, boolean crack) {
        this(device, queue, arena, surfaceFormat, crack, false);
    }

    public ParticlePipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat, boolean crack,
            boolean repeat) {
        this.crack = crack;
        this.repeat = repeat;
        this.device = device;
        this.queue = queue;
        this.arena = arena;

        MemorySegment shader = createShader();

        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 2).fill((byte) 0);
        MemorySegment cameraEntry = entries.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(cameraEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(cameraEntry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment cameraBufferLayout = WGPUBindGroupLayoutEntry.buffer(cameraEntry);
        WGPUBufferBindingLayout.type(cameraBufferLayout, WebGPU.WGPUBufferBindingType_Uniform());
        WGPUBufferBindingLayout.hasDynamicOffset(cameraBufferLayout, 1);
        MemorySegment vertsEntry = entries.asSlice(entryStride, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(vertsEntry, 1);
        WGPUBindGroupLayoutEntry.visibility(vertsEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment vertsBuffer = WGPUBindGroupLayoutEntry.buffer(vertsEntry);
        WGPUBufferBindingLayout.type(vertsBuffer, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        WGPUBufferBindingLayout.hasDynamicOffset(vertsBuffer, 1);
        MemorySegment layout0Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout0Descriptor, 2);
        WGPUBindGroupLayoutDescriptor.entries(layout0Descriptor, entries);
        layout0 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout0Descriptor), "particle layout0");

        MemorySegment entries1 = arena.allocate(entryStride * 4).fill((byte) 0);
        for (int i = 0; i < 4; i++) {
            MemorySegment entry = entries1.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(entry, i);
            WGPUBindGroupLayoutEntry.visibility(entry,
                    i < 2 ? Wgpu.SHADER_STAGE_FRAGMENT : Wgpu.SHADER_STAGE_VERTEX);
            if ((i & 1) == 0) {
                MemorySegment textureLayout = WGPUBindGroupLayoutEntry.texture(entry);
                WGPUTextureBindingLayout.sampleType(textureLayout, WebGPU.WGPUTextureSampleType_Float());
                WGPUTextureBindingLayout.viewDimension(textureLayout, WebGPU.WGPUTextureViewDimension_2D());
            } else {
                MemorySegment samplerLayout = WGPUBindGroupLayoutEntry.sampler(entry);
                WGPUSamplerBindingLayout.type(samplerLayout, WebGPU.WGPUSamplerBindingType_Filtering());
            }
        }
        MemorySegment layout1Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout1Descriptor, 4);
        WGPUBindGroupLayoutDescriptor.entries(layout1Descriptor, entries1);
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "particle layout1");

        MemorySegment layouts = arena.allocate(16);
        layouts.set(ValueLayout.ADDRESS, 0, layout0);
        layouts.set(ValueLayout.ADDRESS, 8, layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        MemorySegment pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "particle pipeline layout");

        sampler = createSampler(WebGPU.WGPUFilterMode_Nearest());
        lightSampler = createSampler(WebGPU.WGPUFilterMode_Linear());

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
        WGPUBlendComponent.srcFactor(blendColor, crack
                ? WebGPU.WGPUBlendFactor_Dst() : WebGPU.WGPUBlendFactor_SrcAlpha());
        WGPUBlendComponent.dstFactor(blendColor, crack
                ? WebGPU.WGPUBlendFactor_Src() : WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
        MemorySegment blendAlpha = WGPUBlendState.alpha(blend);
        WGPUBlendComponent.operation(blendAlpha, WebGPU.WGPUBlendOperation_Add());
        WGPUBlendComponent.srcFactor(blendAlpha, WebGPU.WGPUBlendFactor_One());
        WGPUBlendComponent.dstFactor(blendAlpha, crack
                ? WebGPU.WGPUBlendFactor_Zero() : WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
        WGPUColorTargetState.blend(target, blend);

        MemorySegment fragment = arena.allocate(WGPUFragmentState.layout()).fill((byte) 0);
        WGPUFragmentState.module(fragment, shader);
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs"));
        WGPUFragmentState.targetCount(fragment, 1);
        WGPUFragmentState.targets(fragment, target);

        MemorySegment primitive = arena.allocate(WGPUPrimitiveState.layout()).fill((byte) 0);
        WGPUPrimitiveState.topology(primitive, WebGPU.WGPUPrimitiveTopology_TriangleList());
        WGPUPrimitiveState.frontFace(primitive, WebGPU.WGPUFrontFace_CCW());
        WGPUPrimitiveState.cullMode(primitive, crack ? WebGPU.WGPUCullMode_Back() : WebGPU.WGPUCullMode_None());

        MemorySegment multisample = arena.allocate(WGPUMultisampleState.layout()).fill((byte) 0);
        WGPUMultisampleState.count(multisample, 1);
        WGPUMultisampleState.mask(multisample, -1);

        MemorySegment depthStencil = arena.allocate(WGPUDepthStencilState.layout()).fill((byte) 0);
        WGPUDepthStencilState.format(depthStencil, WebGPU.WGPUTextureFormat_Depth32Float());
        // Vanilla particles test depth but don't write it; the crack overlay
        // writes depth and pulls forward with Forge's polygon offset, mirrored
        // as wgpu depth bias (units -> constant, factor -> slope scale).
        WGPUDepthStencilState.depthWriteEnabled(depthStencil, crack ? 1 : 0);
        WGPUDepthStencilState.depthCompare(depthStencil, WebGPU.WGPUCompareFunction_LessEqual());
        if (crack) {
            WGPUDepthStencilState.depthBias(depthStencil, -10);
            WGPUDepthStencilState.depthBiasSlopeScale(depthStencil, -1.0f);
        }
        Wgpu.stencilDefaults(WGPUDepthStencilState.stencilFront(depthStencil));
        Wgpu.stencilDefaults(WGPUDepthStencilState.stencilBack(depthStencil));

        pipeline = createPipeline(vertex, primitive, multisample, fragment, depthStencil, pipelineLayout);

        ring = new GpuRingBuffer(device, queue, arena, CAMERA_SLOT + START_VERTICES * VERTEX_FLOATS * 4, 3,
                Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_UNIFORM, "particle verts");
        dynamicOffsets = arena.allocate(8, 4);
        bindGroup0 = createBindGroup0();
    }

    private MemorySegment createPipeline(MemorySegment vertex, MemorySegment primitive,
            MemorySegment multisample, MemorySegment fragment, MemorySegment depthStencil, MemorySegment pipelineLayout) {
        MemorySegment descriptor = arena.allocate(WGPURenderPipelineDescriptor.layout()).fill((byte) 0);
        WGPURenderPipelineDescriptor.layout(descriptor, pipelineLayout);
        WGPURenderPipelineDescriptor.vertex(descriptor, vertex);
        WGPURenderPipelineDescriptor.primitive(descriptor, primitive);
        WGPURenderPipelineDescriptor.multisample(descriptor, multisample);
        WGPURenderPipelineDescriptor.fragment(descriptor, fragment);
        WGPURenderPipelineDescriptor.depthStencil(descriptor, depthStencil);
        return Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "particle pipeline");
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "particle shader");
    }

    private MemorySegment createSampler(int filter) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
            int address = repeat ? WebGPU.WGPUAddressMode_Repeat() : WebGPU.WGPUAddressMode_ClampToEdge();
            WGPUSamplerDescriptor.addressModeU(descriptor, address);
            WGPUSamplerDescriptor.addressModeV(descriptor, address);
            WGPUSamplerDescriptor.addressModeW(descriptor, address);
            WGPUSamplerDescriptor.magFilter(descriptor, filter);
            WGPUSamplerDescriptor.minFilter(descriptor, filter);
            WGPUSamplerDescriptor.mipmapFilter(descriptor, filter == WebGPU.WGPUFilterMode_Linear()
                    ? WebGPU.WGPUMipmapFilterMode_Linear() : WebGPU.WGPUMipmapFilterMode_Nearest());
            WGPUSamplerDescriptor.lodMinClamp(descriptor, 0);
            WGPUSamplerDescriptor.lodMaxClamp(descriptor, 0);
            WGPUSamplerDescriptor.maxAnisotropy(descriptor, (short) 1);
            return Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, descriptor), "particle sampler");
        }
    }

    private MemorySegment createBindGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = scratch.allocate(bindStride * 2).fill((byte) 0);
            MemorySegment cameraBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(cameraBinding, 0);
            WGPUBindGroupEntry.buffer(cameraBinding, ring.buffer());
            WGPUBindGroupEntry.offset(cameraBinding, 0);
            WGPUBindGroupEntry.size(cameraBinding, CAMERA_BYTES);
            MemorySegment vertsBinding = bindings.asSlice(bindStride, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(vertsBinding, 1);
            WGPUBindGroupEntry.buffer(vertsBinding, ring.buffer());
            WGPUBindGroupEntry.offset(vertsBinding, 0);
            WGPUBindGroupEntry.size(vertsBinding, ring.slotBytes() - CAMERA_SLOT);
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout0);
            WGPUBindGroupDescriptor.entryCount(descriptor, 2);
            WGPUBindGroupDescriptor.entries(descriptor, bindings);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "particle group0");
        }
    }

    private MemorySegment bindGroupFor(int glId, MemorySegment view, MemorySegment lightView) {
        MemorySegment existing = bindGroups.get(glId);
        if (existing != null) {
            return existing;
        }
        try (Arena scratch = Arena.ofConfined()) {
            long stride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = scratch.allocate(stride * 4).fill((byte) 0);
            MemorySegment textureBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(textureBinding, 0);
            WGPUBindGroupEntry.textureView(textureBinding, view);
            MemorySegment samplerBinding = bindings.asSlice(stride, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(samplerBinding, 1);
            WGPUBindGroupEntry.sampler(samplerBinding, sampler);
            MemorySegment lightBinding = bindings.asSlice(stride * 2, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(lightBinding, 2);
            WGPUBindGroupEntry.textureView(lightBinding, lightView);
            MemorySegment lightSamplerBinding = bindings.asSlice(stride * 3, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(lightSamplerBinding, 3);
            WGPUBindGroupEntry.sampler(lightSamplerBinding, lightSampler);
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout1);
            WGPUBindGroupDescriptor.entryCount(descriptor, 4);
            WGPUBindGroupDescriptor.entries(descriptor, bindings);
            MemorySegment created = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "particle group1");
            bindGroups.put(glId, created);
            return created;
        }
    }

    public void invalidate(int glId) {
        MemorySegment group = bindGroups.remove(glId);
        if (group != null) {
            WebGPU.wgpuBindGroupRelease(group);
        }
    }

    /** Starts a frame: writes the camera block (mv then proj, both column-major
     * 16, then the terrain fog block's 8 floats). Positions are already
     * camera-relative, so mv is the rotation-only modelview. */
    public void beginFrame(float[] mv, float[] proj, float[] fog) {
        vertexCount = 0;
        runCount = 0;
        MemorySegment staging = ring.staging();
        for (int i = 0; i < 16; i++) {
            staging.set(ValueLayout.JAVA_FLOAT, i * 4L, mv[i]);
            staging.set(ValueLayout.JAVA_FLOAT, 64 + i * 4L, proj[i]);
        }
        for (int i = 0; i < 4; i++) {
            // FogCapture.snapshot is (mode, start, end, density); the shader
            // block is (start, end, density, mode), as in TerrainPipeline.
            // Copied straight, the shader read start = mode and end = the
            // real start: everything fogged out far too close (in the End,
            // within ten blocks).
            staging.set(ValueLayout.JAVA_FLOAT, 128 + i * 4L, fog[(i + 1) & 3]);
            staging.set(ValueLayout.JAVA_FLOAT, 144 + i * 4L, fog[4 + i]);
        }
    }

    /** Appends one triangle vertex (11 floats). Texture runs split draws. */
    public void vertex(int glTexture, float x, float y, float z, float u, float v,
            float r, float g, float b, float a, float lu, float lv) {
        long needed = CAMERA_SLOT + (long) (vertexCount + 1) * VERTEX_FLOATS * 4;
        if (needed > ring.slotBytes()) {
            if (!ring.ensure(needed * 2, MAX_SLOT_BYTES)) {
                overflowed++;
                return;
            }
            WebGPU.wgpuBindGroupRelease(bindGroup0);
            bindGroup0 = createBindGroup0();
        }
        if (runCount == 0 || runTexture[runCount - 1] != glTexture) {
            if (runCount == runTexture.length) {
                runTexture = java.util.Arrays.copyOf(runTexture, runCount * 2);
                runStart = java.util.Arrays.copyOf(runStart, runCount * 2);
            }
            runTexture[runCount] = glTexture;
            runStart[runCount] = vertexCount;
            runCount++;
        }
        MemorySegment staging = ring.staging();
        long at = CAMERA_SLOT + (long) vertexCount * VERTEX_FLOATS * 4;
        // Written field by field: a scratch array here was one allocation
        // per particle vertex, a quarter of the client thread's allocation.
        staging.set(ValueLayout.JAVA_FLOAT, at, x);
        staging.set(ValueLayout.JAVA_FLOAT, at + 4, y);
        staging.set(ValueLayout.JAVA_FLOAT, at + 8, z);
        staging.set(ValueLayout.JAVA_FLOAT, at + 12, u);
        staging.set(ValueLayout.JAVA_FLOAT, at + 16, v);
        staging.set(ValueLayout.JAVA_FLOAT, at + 20, r);
        staging.set(ValueLayout.JAVA_FLOAT, at + 24, g);
        staging.set(ValueLayout.JAVA_FLOAT, at + 28, b);
        staging.set(ValueLayout.JAVA_FLOAT, at + 32, a);
        staging.set(ValueLayout.JAVA_FLOAT, at + 36, lu);
        staging.set(ValueLayout.JAVA_FLOAT, at + 40, lv);
        vertexCount++;
    }

    public int overflowed() {
        return overflowed;
    }

    public long totalDrawn() {
        return totalDrawn;
    }

    public int vertices() {
        return vertexCount;
    }

    /** Draws the frame's particles in emission order and resets. */
    public void draw(MemorySegment pass, MemorySegment lightView) {
        if (vertexCount == 0) {
            return;
        }
        long slot = ring.uploadNext(CAMERA_SLOT + (long) vertexCount * VERTEX_FLOATS * 4);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) slot);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) (slot + CAMERA_SLOT));
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup0, 2, dynamicOffsets);
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipeline);
        boolean lightOk = lightView != null && !lightView.equals(MemorySegment.NULL);
        int currentTexture = -1;
        for (int run = 0; run < runCount; run++) {
            int end = run + 1 < runCount ? runStart[run + 1] : vertexCount;
            if (!lightOk) {
                continue;
            }
            int texture = runTexture[run];
            MemorySegment view = JavaTextures.viewFor(texture);
            if (view == null || view.equals(MemorySegment.NULL)) {
                continue;
            }
            if (texture != currentTexture) {
                WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, bindGroupFor(texture, view, lightView), 0,
                        MemorySegment.NULL);
                currentTexture = texture;
            }
            noteDrawn(end - runStart[run]);
            WebGPU.wgpuRenderPassEncoderDraw(pass, end - runStart[run], 1, runStart[run], 0);
        }
        vertexCount = 0;
        runCount = 0;
    }

    private void noteDrawn(int n) {
        totalDrawn += n;
    }

    @Override
    public void close() {
        // The owning probe closes the device; buffers and groups die with it.
    }
}
