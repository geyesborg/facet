/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.JavaSky;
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
 * Draws {@link JavaSky}'s per-frame records: vanilla's surface sky, before the
 * terrain in the world pass. Vertices live in one storage buffer (static sky
 * geometry first, the frame's dynamic sunrise fan / void box after it); each
 * record is one instanced draw whose instance index selects its model matrix,
 * colour, UV transform and texture. Depth is neither tested nor written, as in
 * vanilla's sky (depth mask off, drawn over the cleared buffer first).
 */
public final class SkyPipeline implements AutoCloseable {
    private static final int MAX_DRAWS = 8;
    /** model(16) color(4) uv(4) info(4 u32) floats per draw. */
    private static final int DRAW_BYTES = 28 * 4;
    private static final int CAMERA_BYTES = 40 * 4;
    private static final int DYNAMIC_VERTICES = 64;

    private static final String WGSL = """
        struct Cam { mvp: mat4x4<f32>, mv: mat4x4<f32>, fog: vec4<f32>, fog_color: vec4<f32> };
        // info: x first vertex, y fan, z texture (0 none, 1 sun, 2 moon), w fog
        struct Draw { model: mat4x4<f32>, color: vec4<f32>, uv: vec4<f32>, info: vec4<u32> };
        @group(0) @binding(0) var<uniform> cam: Cam;
        @group(0) @binding(1) var<storage, read> draws: array<Draw>;
        @group(0) @binding(2) var<storage, read> verts: array<f32>;
        @group(0) @binding(3) var sun: texture_2d<f32>;
        @group(0) @binding(4) var moon: texture_2d<f32>;
        @group(0) @binding(5) var samp: sampler;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) color: vec4<f32>,
            @location(2) fog_dist: f32,
            @location(3) @interpolate(flat) draw: u32,
        };

        @vertex
        fn vs(@builtin(vertex_index) vi: u32, @builtin(instance_index) ii: u32) -> VOut {
            let d = draws[ii];
            var local = 0u;
            if (d.info.y != 0u) {
                // GL triangle fan: (0, t+1, t+2) per triangle t.
                let t = vi / 3u;
                let c = vi % 3u;
                local = select(t + c, 0u, c == 0u);
            } else {
                let corner = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
                local = (vi / 6u) * 4u + corner[vi % 6u];
            }
            let b = (d.info.x + local) * 9u;
            let p = d.model * vec4<f32>(verts[b], verts[b + 1u], verts[b + 2u], 1.0);
            var out: VOut;
            out.clip = cam.mvp * p;
            out.clip.z = (out.clip.z + out.clip.w) * 0.5;
            let eye = (cam.mv * p).xyz;
            out.fog_dist = select(abs(eye.z), length(eye), cam.fog_color.a > 0.5);
            out.uv = d.uv.xy + vec2<f32>(verts[b + 3u], verts[b + 4u]) * d.uv.zw;
            out.color = vec4<f32>(verts[b + 5u], verts[b + 6u], verts[b + 7u], verts[b + 8u]) * d.color;
            out.draw = ii;
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            let d = draws[input.draw];
            let s = textureSample(sun, samp, input.uv);
            let m = textureSample(moon, samp, input.uv);
            var c = input.color;
            if (d.info.z == 1u) {
                c = c * s;
            } else if (d.info.z == 2u) {
                c = c * m;
            }
            var rgb = c.rgb;
            let mode = u32(cam.fog.w);
            if (d.info.w != 0u && mode != 0u) {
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
    private final MemorySegment[] pipelines = new MemorySegment[4];
    private final MemorySegment cameraBuffer;
    private final MemorySegment drawBuffer;
    private final MemorySegment vertexBuffer;
    private final MemorySegment sampler;
    private final MemorySegment cameraStaging;
    private final MemorySegment drawStaging;
    private final MemorySegment dynamicStaging;
    private final int staticVertices;
    private MemorySegment group = MemorySegment.NULL;
    private MemorySegment groupSun = MemorySegment.NULL;
    private MemorySegment groupMoon = MemorySegment.NULL;
    private boolean closed;

    public SkyPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        this.arena = arena;
        float[] statics = JavaSky.staticVertices();
        staticVertices = statics.length / JavaSky.FLOATS;
        cameraBuffer = buffer(CAMERA_BYTES, Wgpu.BUFFER_USAGE_UNIFORM, "sky camera");
        drawBuffer = buffer(MAX_DRAWS * DRAW_BYTES, Wgpu.BUFFER_USAGE_STORAGE, "sky draws");
        long vertexBytes = (long) (staticVertices + DYNAMIC_VERTICES) * JavaSky.FLOATS * 4;
        vertexBuffer = buffer(vertexBytes, Wgpu.BUFFER_USAGE_STORAGE, "sky vertices");
        MemorySegment staticStaging = arena.allocate((long) statics.length * 4, 4);
        MemorySegment.copy(statics, 0, staticStaging, ValueLayout.JAVA_FLOAT, 0, statics.length);
        WebGPU.wgpuQueueWriteBuffer(queue, vertexBuffer, 0, staticStaging, (long) statics.length * 4);
        cameraStaging = arena.allocate(CAMERA_BYTES, 16);
        drawStaging = arena.allocate(MAX_DRAWS * DRAW_BYTES, 16);
        dynamicStaging = arena.allocate((long) DYNAMIC_VERTICES * JavaSky.FLOATS * 4, 4);

        MemorySegment samplerDescriptor = arena.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
        WGPUSamplerDescriptor.addressModeU(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.addressModeV(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.addressModeW(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.magFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.minFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.mipmapFilter(samplerDescriptor, WebGPU.WGPUMipmapFilterMode_Nearest());
        WGPUSamplerDescriptor.lodMaxClamp(samplerDescriptor, 0);
        WGPUSamplerDescriptor.maxAnisotropy(samplerDescriptor, (short) 1);
        sampler = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, samplerDescriptor), "sky sampler");

        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        WGPUChainedStruct.sType(WGPUShaderSourceWGSL.chain(wgsl), WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        shader = Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "sky shader");

        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 6).fill((byte) 0);
        for (int i = 0; i < 6; i++) {
            MemorySegment entry = entries.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(entry, i);
            WGPUBindGroupLayoutEntry.visibility(entry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
            if (i == 0) {
                WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry), WebGPU.WGPUBufferBindingType_Uniform());
            } else if (i <= 2) {
                WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry),
                        WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
            } else if (i <= 4) {
                MemorySegment texture = WGPUBindGroupLayoutEntry.texture(entry);
                WGPUTextureBindingLayout.sampleType(texture, WebGPU.WGPUTextureSampleType_Float());
                WGPUTextureBindingLayout.viewDimension(texture, WebGPU.WGPUTextureViewDimension_2D());
            } else {
                WGPUSamplerBindingLayout.type(WGPUBindGroupLayoutEntry.sampler(entry),
                        WebGPU.WGPUSamplerBindingType_Filtering());
            }
        }
        MemorySegment layoutDescriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layoutDescriptor, 6);
        WGPUBindGroupLayoutDescriptor.entries(layoutDescriptor, entries);
        layout = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layoutDescriptor), "sky layout");
        MemorySegment layouts = arena.allocate(8);
        layouts.set(ValueLayout.ADDRESS, 0, layout);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 1);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "sky pipeline layout");
        for (int mode = 0; mode < 4; mode++) {
            pipelines[mode] = createPipeline(surfaceFormat, mode);
        }
    }

    private MemorySegment buffer(long bytes, long usage, String name) {
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
        WGPUBufferDescriptor.size(descriptor, (bytes + 15) & ~15L);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
    }

    private MemorySegment createPipeline(int surfaceFormat, int mode) {
        MemorySegment vertex = arena.allocate(WGPUVertexState.layout()).fill((byte) 0);
        WGPUVertexState.module(vertex, shader);
        WGPUVertexState.entryPoint(vertex, Wgpu.stringView(arena, "vs"));
        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, surfaceFormat);
        WGPUColorTargetState.writeMask(target, 0xFL);
        if (mode == JavaSky.MODE_ALPHA || mode == JavaSky.MODE_ADD) {
            // tryBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA | ONE, ONE, ZERO).
            MemorySegment blend = arena.allocate(WGPUBlendState.layout()).fill((byte) 0);
            MemorySegment color = WGPUBlendState.color(blend);
            WGPUBlendComponent.operation(color, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(color, WebGPU.WGPUBlendFactor_SrcAlpha());
            WGPUBlendComponent.dstFactor(color, mode == JavaSky.MODE_ADD
                    ? WebGPU.WGPUBlendFactor_One() : WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
            MemorySegment alpha = WGPUBlendState.alpha(blend);
            WGPUBlendComponent.operation(alpha, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(alpha, WebGPU.WGPUBlendFactor_One());
            WGPUBlendComponent.dstFactor(alpha, WebGPU.WGPUBlendFactor_Zero());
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
        WGPURenderPipelineDescriptor.depthStencil(descriptor, Wgpu.depthOff(arena));
        return Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "sky pipeline " + mode);
    }

    /** A texture was invalidated: the bind group may reference a destroyed view. */
    public void forgetTextures() {
        if (!group.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(group);
        }
        group = MemorySegment.NULL;
        groupSun = MemorySegment.NULL;
        groupMoon = MemorySegment.NULL;
    }

    /** Records {@code frame} into {@code pass} with the sky's view-projection,
     * modelview and fog (FogCapture layout). */
    public void draw(MemorySegment pass, JavaSky.Frame frame, float[] mvp, float[] mv, float[] fog,
            MemorySegment sunView, MemorySegment moonView) {
        if (!frame.valid || frame.drawCount == 0 || sunView.equals(MemorySegment.NULL)
                || moonView.equals(MemorySegment.NULL)) {
            return;
        }
        if (group.equals(MemorySegment.NULL) || !sunView.equals(groupSun) || !moonView.equals(groupMoon)) {
            forgetTextures();
            group = createGroup(sunView, moonView);
            groupSun = sunView;
            groupMoon = moonView;
        }
        MemorySegment.copy(mvp, 0, cameraStaging, ValueLayout.JAVA_FLOAT, 0, 16);
        MemorySegment.copy(mv, 0, cameraStaging, ValueLayout.JAVA_FLOAT, 64, 16);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 128, fog[1]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 132, fog[2]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 136, fog[3]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 140, fog[0]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 144, fog[4]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 148, fog[5]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 152, fog[6]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 156, fog[7]);
        WebGPU.wgpuQueueWriteBuffer(queue, cameraBuffer, 0, cameraStaging, CAMERA_BYTES);
        int count = Math.min(frame.drawCount, MAX_DRAWS);
        for (int i = 0; i < count; i++) {
            JavaSky.Draw d = frame.draws[i];
            long o = (long) i * DRAW_BYTES;
            MemorySegment.copy(d.model, 0, drawStaging, ValueLayout.JAVA_FLOAT, o, 16);
            MemorySegment.copy(d.color, 0, drawStaging, ValueLayout.JAVA_FLOAT, o + 64, 4);
            MemorySegment.copy(d.uv, 0, drawStaging, ValueLayout.JAVA_FLOAT, o + 80, 4);
            drawStaging.set(ValueLayout.JAVA_INT, o + 96, d.dynamic ? staticVertices + d.first : d.first);
            drawStaging.set(ValueLayout.JAVA_INT, o + 100, d.fan ? 1 : 0);
            drawStaging.set(ValueLayout.JAVA_INT, o + 104, d.texture);
            drawStaging.set(ValueLayout.JAVA_INT, o + 108, d.mode == JavaSky.MODE_FOG ? 1 : 0);
        }
        WebGPU.wgpuQueueWriteBuffer(queue, drawBuffer, 0, drawStaging, (long) count * DRAW_BYTES);
        int dynamicFloats = Math.min(frame.dynamicVertices, DYNAMIC_VERTICES) * JavaSky.FLOATS;
        if (dynamicFloats > 0) {
            MemorySegment.copy(frame.dynamic, 0, dynamicStaging, ValueLayout.JAVA_FLOAT, 0, dynamicFloats);
            WebGPU.wgpuQueueWriteBuffer(queue, vertexBuffer, (long) staticVertices * JavaSky.FLOATS * 4,
                    dynamicStaging, (long) dynamicFloats * 4);
        }
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, group, 0, MemorySegment.NULL);
        for (int i = 0; i < count; i++) {
            JavaSky.Draw d = frame.draws[i];
            int vertices = d.fan ? Math.max(0, d.count - 2) * 3 : d.count / 4 * 6;
            if (vertices == 0) {
                continue;
            }
            WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipelines[d.mode]);
            WebGPU.wgpuRenderPassEncoderDraw(pass, vertices, 1, 0, i);
        }
    }

    private MemorySegment createGroup(MemorySegment sunView, MemorySegment moonView) {
        try (Arena scratch = Arena.ofConfined()) {
            long stride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment entries = scratch.allocate(stride * 6).fill((byte) 0);
            MemorySegment[] buffers = {cameraBuffer, drawBuffer, vertexBuffer};
            long[] sizes = {CAMERA_BYTES, (long) MAX_DRAWS * DRAW_BYTES,
                    (long) (staticVertices + DYNAMIC_VERTICES) * JavaSky.FLOATS * 4};
            for (int i = 0; i < 6; i++) {
                MemorySegment entry = entries.asSlice(stride * i, WGPUBindGroupEntry.layout());
                WGPUBindGroupEntry.binding(entry, i);
                if (i <= 2) {
                    WGPUBindGroupEntry.buffer(entry, buffers[i]);
                    WGPUBindGroupEntry.offset(entry, 0);
                    WGPUBindGroupEntry.size(entry, sizes[i]);
                } else if (i == 3) {
                    WGPUBindGroupEntry.textureView(entry, sunView);
                } else if (i == 4) {
                    WGPUBindGroupEntry.textureView(entry, moonView);
                } else {
                    WGPUBindGroupEntry.sampler(entry, sampler);
                }
            }
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout);
            WGPUBindGroupDescriptor.entryCount(descriptor, 6);
            WGPUBindGroupDescriptor.entries(descriptor, entries);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "sky bind group");
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        forgetTextures();
        for (MemorySegment pipeline : pipelines) {
            WebGPU.wgpuRenderPipelineRelease(pipeline);
        }
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout);
        WebGPU.wgpuShaderModuleRelease(shader);
        WebGPU.wgpuSamplerRelease(sampler);
        for (MemorySegment buffer : new MemorySegment[] {cameraBuffer, drawBuffer, vertexBuffer}) {
            WebGPU.wgpuBufferDestroy(buffer);
            WebGPU.wgpuBufferRelease(buffer);
        }
    }
}
