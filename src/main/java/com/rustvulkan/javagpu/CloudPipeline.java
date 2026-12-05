/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.JavaClouds;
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
import com.rustvulkan.wgpu.WGPUSamplerBindingLayout;
import com.rustvulkan.wgpu.WGPUSamplerDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WGPUTextureBindingLayout;
import com.rustvulkan.wgpu.WGPUVertexState;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Draws {@link JavaClouds}: vanilla's cloud quads after the terrain, depth
 * tested (LEQUAL) and depth written as in vanilla. Fancy clouds keep vanilla's
 * two passes: depth only, then colour with alpha blending where the depth
 * matches, so only the nearest cloud face blends. Alpha test GREATER 0.1 and
 * the world fog apply as in the fixed-function state vanilla draws with.
 */
public final class CloudPipeline implements AutoCloseable {
    private static final int CAMERA_BYTES = 40 * 4;

    private static final String WGSL = """
        struct Cam { mvp: mat4x4<f32>, mv: mat4x4<f32>, fog: vec4<f32>, fog_color: vec4<f32> };
        @group(0) @binding(0) var<uniform> cam: Cam;
        @group(0) @binding(1) var<storage, read> verts: array<f32>;
        @group(0) @binding(2) var tex: texture_2d<f32>;
        @group(0) @binding(3) var samp: sampler;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) color: vec4<f32>,
            @location(2) fog_dist: f32,
        };

        @vertex
        fn vs(@builtin(vertex_index) vi: u32) -> VOut {
            let corner = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let b = ((vi / 6u) * 4u + corner[vi % 6u]) * 9u;
            let p = vec4<f32>(verts[b], verts[b + 1u], verts[b + 2u], 1.0);
            var out: VOut;
            out.clip = cam.mvp * p;
            out.clip.z = (out.clip.z + out.clip.w) * 0.5;
            let eye = (cam.mv * p).xyz;
            out.fog_dist = select(abs(eye.z), length(eye), cam.fog_color.a > 0.5);
            out.uv = vec2<f32>(verts[b + 3u], verts[b + 4u]);
            out.color = vec4<f32>(verts[b + 5u], verts[b + 6u], verts[b + 7u], verts[b + 8u]);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            let c = input.color * textureSample(tex, samp, input.uv);
            if (c.a <= 0.1) {
                discard;
            }
            var rgb = c.rgb;
            let mode = u32(cam.fog.w);
            if (mode != 0u) {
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
    private final MemorySegment shader;
    private final MemorySegment layout;
    private final MemorySegment pipelineLayout;
    private final MemorySegment depthPass;
    private final MemorySegment colorPass;
    private final MemorySegment cameraBuffer;
    private final MemorySegment vertexBuffer;
    private final MemorySegment sampler;
    private final MemorySegment cameraStaging;
    private final MemorySegment vertexStaging;
    private MemorySegment group = MemorySegment.NULL;
    private MemorySegment groupView = MemorySegment.NULL;
    private boolean closed;

    public CloudPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        this.arena = arena;
        cameraBuffer = buffer(CAMERA_BYTES, Wgpu.BUFFER_USAGE_UNIFORM, "cloud camera");
        long vertexBytes = (long) JavaClouds.MAX_VERTICES * JavaClouds.FLOATS * 4;
        vertexBuffer = buffer(vertexBytes, Wgpu.BUFFER_USAGE_STORAGE, "cloud vertices");
        cameraStaging = arena.allocate(CAMERA_BYTES, 16);
        vertexStaging = arena.allocate(vertexBytes, 4);

        MemorySegment samplerDescriptor = arena.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
        WGPUSamplerDescriptor.addressModeU(samplerDescriptor, WebGPU.WGPUAddressMode_Repeat());
        WGPUSamplerDescriptor.addressModeV(samplerDescriptor, WebGPU.WGPUAddressMode_Repeat());
        WGPUSamplerDescriptor.addressModeW(samplerDescriptor, WebGPU.WGPUAddressMode_Repeat());
        WGPUSamplerDescriptor.magFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.minFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.mipmapFilter(samplerDescriptor, WebGPU.WGPUMipmapFilterMode_Nearest());
        WGPUSamplerDescriptor.lodMaxClamp(samplerDescriptor, 0);
        WGPUSamplerDescriptor.maxAnisotropy(samplerDescriptor, (short) 1);
        sampler = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, samplerDescriptor), "cloud sampler");

        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        WGPUChainedStruct.sType(WGPUShaderSourceWGSL.chain(wgsl), WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        shader = Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "cloud shader");

        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 4).fill((byte) 0);
        for (int i = 0; i < 4; i++) {
            MemorySegment entry = entries.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(entry, i);
            WGPUBindGroupLayoutEntry.visibility(entry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
            if (i == 0) {
                WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry), WebGPU.WGPUBufferBindingType_Uniform());
            } else if (i == 1) {
                WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry),
                        WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
            } else if (i == 2) {
                MemorySegment texture = WGPUBindGroupLayoutEntry.texture(entry);
                WGPUTextureBindingLayout.sampleType(texture, WebGPU.WGPUTextureSampleType_Float());
                WGPUTextureBindingLayout.viewDimension(texture, WebGPU.WGPUTextureViewDimension_2D());
            } else {
                WGPUSamplerBindingLayout.type(WGPUBindGroupLayoutEntry.sampler(entry),
                        WebGPU.WGPUSamplerBindingType_Filtering());
            }
        }
        MemorySegment layoutDescriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layoutDescriptor, 4);
        WGPUBindGroupLayoutDescriptor.entries(layoutDescriptor, entries);
        layout = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layoutDescriptor), "cloud layout");
        MemorySegment layouts = arena.allocate(8);
        layouts.set(ValueLayout.ADDRESS, 0, layout);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 1);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "cloud pipeline layout");
        depthPass = createPipeline(surfaceFormat, false);
        colorPass = createPipeline(surfaceFormat, true);
    }

    private MemorySegment buffer(long bytes, long usage, String name) {
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
        WGPUBufferDescriptor.size(descriptor, (bytes + 15) & ~15L);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
    }

    private MemorySegment createPipeline(int surfaceFormat, boolean color) {
        MemorySegment vertex = arena.allocate(WGPUVertexState.layout()).fill((byte) 0);
        WGPUVertexState.module(vertex, shader);
        WGPUVertexState.entryPoint(vertex, Wgpu.stringView(arena, "vs"));
        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, surfaceFormat);
        WGPUColorTargetState.writeMask(target, color ? 0xFL : 0L);
        if (color) {
            MemorySegment blend = arena.allocate(WGPUBlendState.layout()).fill((byte) 0);
            MemorySegment c = WGPUBlendState.color(blend);
            WGPUBlendComponent.operation(c, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(c, WebGPU.WGPUBlendFactor_SrcAlpha());
            WGPUBlendComponent.dstFactor(c, WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
            MemorySegment a = WGPUBlendState.alpha(blend);
            WGPUBlendComponent.operation(a, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(a, WebGPU.WGPUBlendFactor_One());
            WGPUBlendComponent.dstFactor(a, WebGPU.WGPUBlendFactor_Zero());
            WGPUColorTargetState.blend(target, blend);
        }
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
                Wgpu.depthOn(arena, WebGPU.WGPUCompareFunction_LessEqual(), true));
        return Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor),
                color ? "cloud colour pipeline" : "cloud depth pipeline");
    }

    /** A texture was invalidated: the bind group may reference a destroyed view. */
    public void forgetTextures() {
        if (!group.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(group);
        }
        group = MemorySegment.NULL;
        groupView = MemorySegment.NULL;
    }

    /** Records this frame's clouds into {@code pass} (after the terrain). */
    public void draw(MemorySegment pass, MemorySegment view) {
        if (!JavaClouds.valid || JavaClouds.vertexCount == 0 || view.equals(MemorySegment.NULL)) {
            return;
        }
        if (group.equals(MemorySegment.NULL) || !view.equals(groupView)) {
            forgetTextures();
            group = createGroup(view);
            groupView = view;
        }
        float[] fog = JavaClouds.FOG;
        MemorySegment.copy(JavaClouds.MVP, 0, cameraStaging, ValueLayout.JAVA_FLOAT, 0, 16);
        MemorySegment.copy(JavaClouds.MV, 0, cameraStaging, ValueLayout.JAVA_FLOAT, 64, 16);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 128, fog[1]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 132, fog[2]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 136, fog[3]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 140, fog[0]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 144, fog[4]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 148, fog[5]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 152, fog[6]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 156, fog[7]);
        WebGPU.wgpuQueueWriteBuffer(queue, cameraBuffer, 0, cameraStaging, CAMERA_BYTES);
        int floats = JavaClouds.vertexCount * JavaClouds.FLOATS;
        MemorySegment.copy(JavaClouds.VERTICES, 0, vertexStaging, ValueLayout.JAVA_FLOAT, 0, floats);
        WebGPU.wgpuQueueWriteBuffer(queue, vertexBuffer, 0, vertexStaging, (long) floats * 4);
        int vertices = JavaClouds.vertexCount / 4 * 6;
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, group, 0, MemorySegment.NULL);
        if (JavaClouds.fancy) {
            WebGPU.wgpuRenderPassEncoderSetPipeline(pass, depthPass);
            WebGPU.wgpuRenderPassEncoderDraw(pass, vertices, 1, 0, 0);
        }
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, colorPass);
        WebGPU.wgpuRenderPassEncoderDraw(pass, vertices, 1, 0, 0);
    }

    private MemorySegment createGroup(MemorySegment view) {
        try (Arena scratch = Arena.ofConfined()) {
            long stride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment entries = scratch.allocate(stride * 4).fill((byte) 0);
            for (int i = 0; i < 4; i++) {
                MemorySegment entry = entries.asSlice(stride * i, WGPUBindGroupEntry.layout());
                WGPUBindGroupEntry.binding(entry, i);
                if (i == 0) {
                    WGPUBindGroupEntry.buffer(entry, cameraBuffer);
                    WGPUBindGroupEntry.size(entry, CAMERA_BYTES);
                } else if (i == 1) {
                    WGPUBindGroupEntry.buffer(entry, vertexBuffer);
                    WGPUBindGroupEntry.size(entry, (long) JavaClouds.MAX_VERTICES * JavaClouds.FLOATS * 4);
                } else if (i == 2) {
                    WGPUBindGroupEntry.textureView(entry, view);
                } else {
                    WGPUBindGroupEntry.sampler(entry, sampler);
                }
            }
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout);
            WGPUBindGroupDescriptor.entryCount(descriptor, 4);
            WGPUBindGroupDescriptor.entries(descriptor, entries);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "cloud bind group");
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        forgetTextures();
        WebGPU.wgpuRenderPipelineRelease(depthPass);
        WebGPU.wgpuRenderPipelineRelease(colorPass);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout);
        WebGPU.wgpuShaderModuleRelease(shader);
        WebGPU.wgpuSamplerRelease(sampler);
        for (MemorySegment buffer : new MemorySegment[] {cameraBuffer, vertexBuffer}) {
            WebGPU.wgpuBufferDestroy(buffer);
            WebGPU.wgpuBufferRelease(buffer);
        }
    }
}
