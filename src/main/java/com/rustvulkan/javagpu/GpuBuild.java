/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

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
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUFragmentState;
import com.rustvulkan.wgpu.WGPUMultisampleState;
import com.rustvulkan.wgpu.WGPUPipelineLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUPrimitiveState;
import com.rustvulkan.wgpu.WGPURenderPassColorAttachment;
import com.rustvulkan.wgpu.WGPURenderPassDescriptor;
import com.rustvulkan.wgpu.WGPURenderPipelineDescriptor;
import com.rustvulkan.wgpu.WGPUSamplerBindingLayout;
import com.rustvulkan.wgpu.WGPUSamplerDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WGPUTextureBindingLayout;
import com.rustvulkan.wgpu.WGPUTextureDescriptor;
import com.rustvulkan.wgpu.WGPUVertexState;
import com.rustvulkan.wgpu.WebGPU;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Object builders for the Java-owned wgpu backend. wgpu-native copies every
 * descriptor during the create call, so each builder uses a confined scratch
 * arena: nothing accumulates in the long-lived pipeline arenas.
 */
public final class GpuBuild {
    /** Binding kinds for {@link #layout}. */
    public static final int UNIFORM = 0;
    public static final int STORAGE_READ = 1;
    public static final int TEXTURE = 2;
    public static final int TEXTURE_ARRAY = 3;
    public static final int SAMPLER = 4;

    /** Blend modes for {@link #pipeline}. */
    public static final int BLEND_NONE = 0;
    /** Colour SRC_ALPHA / ONE_MINUS_SRC_ALPHA, alpha ONE / ZERO (GL tryBlendFuncSeparate(770, 771, 1, 0)). */
    public static final int BLEND_ALPHA_KEEP_SRC_ALPHA = 1;

    /** Additive colour (ONE, ONE); destination alpha untouched. */
    public static final int BLEND_ADD = 2;

    public static final long WRITE_ALL = 0xFL;
    public static final long WRITE_COLOR = 0x7L;

    /** One bind-group resource: a whole buffer, a texture view or a sampler. */
    public record Bind(int kind, MemorySegment handle, long size) {
        public static Bind buffer(MemorySegment buffer, long size) {
            return new Bind(UNIFORM, buffer, size);
        }

        public static Bind view(MemorySegment view) {
            return new Bind(TEXTURE, view, 0);
        }

        public static Bind sampler(MemorySegment sampler) {
            return new Bind(SAMPLER, sampler, 0);
        }
    }

    private GpuBuild() {
    }

    public static MemorySegment shader(MemorySegment device, String wgsl, String name) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment source = scratch.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
            WGPUChainedStruct.sType(WGPUShaderSourceWGSL.chain(source), WebGPU.WGPUSType_ShaderSourceWGSL());
            WGPUShaderSourceWGSL.code(source, Wgpu.stringView(scratch, wgsl));
            MemorySegment descriptor = scratch.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
            WGPUShaderModuleDescriptor.nextInChain(descriptor, source);
            return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, descriptor), name);
        }
    }

    /** A bind-group layout whose binding numbers are the array indices. */
    public static MemorySegment layout(MemorySegment device, String name, long[] visibility, int[] kinds) {
        try (Arena scratch = Arena.ofConfined()) {
            long stride = WGPUBindGroupLayoutEntry.layout().byteSize();
            MemorySegment entries = scratch.allocate(stride * kinds.length).fill((byte) 0);
            for (int i = 0; i < kinds.length; i++) {
                MemorySegment entry = entries.asSlice(stride * i, WGPUBindGroupLayoutEntry.layout());
                WGPUBindGroupLayoutEntry.binding(entry, i);
                WGPUBindGroupLayoutEntry.visibility(entry, visibility[i]);
                switch (kinds[i]) {
                    case UNIFORM -> WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry),
                            WebGPU.WGPUBufferBindingType_Uniform());
                    case STORAGE_READ -> WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry),
                            WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
                    case TEXTURE, TEXTURE_ARRAY -> {
                        MemorySegment texture = WGPUBindGroupLayoutEntry.texture(entry);
                        WGPUTextureBindingLayout.sampleType(texture, WebGPU.WGPUTextureSampleType_Float());
                        WGPUTextureBindingLayout.viewDimension(texture, kinds[i] == TEXTURE
                                ? WebGPU.WGPUTextureViewDimension_2D() : WebGPU.WGPUTextureViewDimension_2DArray());
                    }
                    case SAMPLER -> WGPUSamplerBindingLayout.type(WGPUBindGroupLayoutEntry.sampler(entry),
                            WebGPU.WGPUSamplerBindingType_Filtering());
                    default -> throw new IllegalArgumentException("binding kind " + kinds[i]);
                }
            }
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupLayoutDescriptor.entryCount(descriptor, kinds.length);
            WGPUBindGroupLayoutDescriptor.entries(descriptor, entries);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, descriptor), name);
        }
    }

    /** A bind group whose binding numbers are the argument indices. */
    public static MemorySegment group(MemorySegment device, MemorySegment layout, String name, Bind... binds) {
        try (Arena scratch = Arena.ofConfined()) {
            long stride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment entries = scratch.allocate(stride * binds.length).fill((byte) 0);
            for (int i = 0; i < binds.length; i++) {
                MemorySegment entry = entries.asSlice(stride * i, WGPUBindGroupEntry.layout());
                WGPUBindGroupEntry.binding(entry, i);
                switch (binds[i].kind()) {
                    case UNIFORM -> {
                        WGPUBindGroupEntry.buffer(entry, binds[i].handle());
                        WGPUBindGroupEntry.size(entry, binds[i].size());
                    }
                    case TEXTURE -> WGPUBindGroupEntry.textureView(entry, binds[i].handle());
                    default -> WGPUBindGroupEntry.sampler(entry, binds[i].handle());
                }
            }
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout);
            WGPUBindGroupDescriptor.entryCount(descriptor, binds.length);
            WGPUBindGroupDescriptor.entries(descriptor, entries);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), name);
        }
    }

    public static MemorySegment pipelineLayout(MemorySegment device, String name, MemorySegment... layouts) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment list = scratch.allocate(ValueLayout.ADDRESS, layouts.length);
            for (int i = 0; i < layouts.length; i++) {
                list.setAtIndex(ValueLayout.ADDRESS, i, layouts[i]);
            }
            MemorySegment descriptor = scratch.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
            WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(descriptor, layouts.length);
            WGPUPipelineLayoutDescriptor.bindGroupLayouts(descriptor, list);
            return Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, descriptor), name);
        }
    }

    public static MemorySegment buffer(MemorySegment device, long size, long usage, String name) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
            WGPUBufferDescriptor.usage(descriptor, usage);
            WGPUBufferDescriptor.size(descriptor, size);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
        }
    }

    /** A single-mip 2D texture (or array, {@code layers > 1}). */
    public static MemorySegment texture(MemorySegment device, int width, int height, int layers, int format,
            long usage, String name) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUTextureDescriptor.layout()).fill((byte) 0);
            WGPUTextureDescriptor.usage(descriptor, usage);
            WGPUTextureDescriptor.dimension(descriptor, WebGPU.WGPUTextureDimension_2D());
            MemorySegment extent = WGPUTextureDescriptor.size(descriptor);
            WGPUExtent3D.width(extent, width);
            WGPUExtent3D.height(extent, height);
            WGPUExtent3D.depthOrArrayLayers(extent, layers);
            WGPUTextureDescriptor.format(descriptor, format);
            WGPUTextureDescriptor.mipLevelCount(descriptor, 1);
            WGPUTextureDescriptor.sampleCount(descriptor, 1);
            return Wgpu.require(WebGPU.wgpuDeviceCreateTexture(device, descriptor), name);
        }
    }

    public static MemorySegment sampler(MemorySegment device, boolean linear, boolean repeat, String name) {
        try (Arena scratch = Arena.ofConfined()) {
            int address = repeat ? WebGPU.WGPUAddressMode_Repeat() : WebGPU.WGPUAddressMode_ClampToEdge();
            int filter = linear ? WebGPU.WGPUFilterMode_Linear() : WebGPU.WGPUFilterMode_Nearest();
            MemorySegment descriptor = scratch.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
            WGPUSamplerDescriptor.addressModeU(descriptor, address);
            WGPUSamplerDescriptor.addressModeV(descriptor, address);
            WGPUSamplerDescriptor.addressModeW(descriptor, address);
            WGPUSamplerDescriptor.magFilter(descriptor, filter);
            WGPUSamplerDescriptor.minFilter(descriptor, filter);
            WGPUSamplerDescriptor.mipmapFilter(descriptor, WebGPU.WGPUMipmapFilterMode_Nearest());
            WGPUSamplerDescriptor.lodMinClamp(descriptor, 0);
            WGPUSamplerDescriptor.lodMaxClamp(descriptor, 0);
            WGPUSamplerDescriptor.maxAnisotropy(descriptor, (short) 1);
            return Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, descriptor), name);
        }
    }

    /** A triangle-list pipeline with no vertex buffers (geometry comes from
     * {@code vertex_index} and storage/uniform data), no culling, one colour
     * target. {@code depthAttachment} must say whether the pass it runs in has
     * the probe's depth attachment; the pipeline never tests or writes it. */
    public static MemorySegment pipeline(MemorySegment device, String name, MemorySegment pipelineLayout,
            MemorySegment shader, String vertexEntry, String fragmentEntry, int format, int blendMode,
            long writeMask, boolean depthAttachment) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment vertex = scratch.allocate(WGPUVertexState.layout()).fill((byte) 0);
            WGPUVertexState.module(vertex, shader);
            WGPUVertexState.entryPoint(vertex, Wgpu.stringView(scratch, vertexEntry));

            MemorySegment target = scratch.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
            WGPUColorTargetState.format(target, format);
            WGPUColorTargetState.writeMask(target, writeMask);
            if (blendMode == BLEND_ALPHA_KEEP_SRC_ALPHA) {
                MemorySegment blend = scratch.allocate(WGPUBlendState.layout()).fill((byte) 0);
                MemorySegment color = WGPUBlendState.color(blend);
                WGPUBlendComponent.operation(color, WebGPU.WGPUBlendOperation_Add());
                WGPUBlendComponent.srcFactor(color, WebGPU.WGPUBlendFactor_SrcAlpha());
                WGPUBlendComponent.dstFactor(color, WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
                MemorySegment alpha = WGPUBlendState.alpha(blend);
                WGPUBlendComponent.operation(alpha, WebGPU.WGPUBlendOperation_Add());
                WGPUBlendComponent.srcFactor(alpha, WebGPU.WGPUBlendFactor_One());
                WGPUBlendComponent.dstFactor(alpha, WebGPU.WGPUBlendFactor_Zero());
                WGPUColorTargetState.blend(target, blend);
            } else if (blendMode == BLEND_ADD) {
                MemorySegment blend = scratch.allocate(WGPUBlendState.layout()).fill((byte) 0);
                MemorySegment color = WGPUBlendState.color(blend);
                WGPUBlendComponent.operation(color, WebGPU.WGPUBlendOperation_Add());
                WGPUBlendComponent.srcFactor(color, WebGPU.WGPUBlendFactor_One());
                WGPUBlendComponent.dstFactor(color, WebGPU.WGPUBlendFactor_One());
                MemorySegment alpha = WGPUBlendState.alpha(blend);
                WGPUBlendComponent.operation(alpha, WebGPU.WGPUBlendOperation_Add());
                WGPUBlendComponent.srcFactor(alpha, WebGPU.WGPUBlendFactor_Zero());
                WGPUBlendComponent.dstFactor(alpha, WebGPU.WGPUBlendFactor_One());
                WGPUColorTargetState.blend(target, blend);
            }
            MemorySegment fragment = scratch.allocate(WGPUFragmentState.layout()).fill((byte) 0);
            WGPUFragmentState.module(fragment, shader);
            WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(scratch, fragmentEntry));
            WGPUFragmentState.targetCount(fragment, 1);
            WGPUFragmentState.targets(fragment, target);

            MemorySegment primitive = scratch.allocate(WGPUPrimitiveState.layout()).fill((byte) 0);
            WGPUPrimitiveState.topology(primitive, WebGPU.WGPUPrimitiveTopology_TriangleList());
            WGPUPrimitiveState.frontFace(primitive, WebGPU.WGPUFrontFace_CCW());
            WGPUPrimitiveState.cullMode(primitive, WebGPU.WGPUCullMode_None());
            MemorySegment multisample = scratch.allocate(WGPUMultisampleState.layout()).fill((byte) 0);
            WGPUMultisampleState.count(multisample, 1);
            WGPUMultisampleState.mask(multisample, -1);

            MemorySegment descriptor = scratch.allocate(WGPURenderPipelineDescriptor.layout()).fill((byte) 0);
            WGPURenderPipelineDescriptor.layout(descriptor, pipelineLayout);
            WGPURenderPipelineDescriptor.vertex(descriptor, vertex);
            WGPURenderPipelineDescriptor.primitive(descriptor, primitive);
            WGPURenderPipelineDescriptor.multisample(descriptor, multisample);
            WGPURenderPipelineDescriptor.fragment(descriptor, fragment);
            if (depthAttachment) {
                WGPURenderPipelineDescriptor.depthStencil(descriptor, Wgpu.depthOff(scratch));
            }
            return Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), name);
        }
    }

    /** Begins a colour-only pass on {@code view}: cleared to opaque black, or
     * loading the existing content. The caller ends and releases it. */
    public static MemorySegment colorPass(MemorySegment encoder, MemorySegment view, boolean clear) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment attachment = scratch.allocate(WGPURenderPassColorAttachment.layout()).fill((byte) 0);
            WGPURenderPassColorAttachment.view(attachment, view);
            WGPURenderPassColorAttachment.depthSlice(attachment, -1);
            WGPURenderPassColorAttachment.loadOp(attachment, clear ? WebGPU.WGPULoadOp_Clear() : WebGPU.WGPULoadOp_Load());
            WGPURenderPassColorAttachment.storeOp(attachment, WebGPU.WGPUStoreOp_Store());
            com.rustvulkan.wgpu.WGPUColor.a(WGPURenderPassColorAttachment.clearValue(attachment), 1.0);
            MemorySegment descriptor = scratch.allocate(WGPURenderPassDescriptor.layout()).fill((byte) 0);
            WGPURenderPassDescriptor.colorAttachmentCount(descriptor, 1);
            WGPURenderPassDescriptor.colorAttachments(descriptor, attachment);
            return Wgpu.require(WebGPU.wgpuCommandEncoderBeginRenderPass(encoder, descriptor), "render pass");
        }
    }

    public static void endPass(MemorySegment pass) {
        WebGPU.wgpuRenderPassEncoderEnd(pass);
        WebGPU.wgpuRenderPassEncoderRelease(pass);
    }
}
