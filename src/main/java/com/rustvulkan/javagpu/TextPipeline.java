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
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUFragmentState;
import com.rustvulkan.wgpu.WGPUMultisampleState;
import com.rustvulkan.wgpu.WGPUOrigin3D;
import com.rustvulkan.wgpu.WGPUPipelineLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUPrimitiveState;
import com.rustvulkan.wgpu.WGPURenderPipelineDescriptor;
import com.rustvulkan.wgpu.WGPUSamplerBindingLayout;
import com.rustvulkan.wgpu.WGPUSamplerDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferLayout;
import com.rustvulkan.wgpu.WGPUTexelCopyTextureInfo;
import com.rustvulkan.wgpu.WGPUTextureBindingLayout;
import com.rustvulkan.wgpu.WGPUTextureDescriptor;
import com.rustvulkan.wgpu.WGPUTextureViewDescriptor;
import com.rustvulkan.wgpu.WGPUVertexState;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Semantic text renderer: one glyph per instance, quads expanded in the vertex
 * shader from GPU-resident font metrics. This is a direct port of the proven
 * Rust `vs_font` math, minus the captured fixed-function state — the semantic
 * path knows its color and transform instead of reading them.
 *
 * <p>Texture model: one 256x256 RGBA8 texture array. Layers 0..255 are the
 * unicode pages ({@code unicode_page_XX.png}), layer 256 is ascii.png copied
 * into the top-left 128x128 corner, so both atlas paths divide by 256.
 *
 * <p>Glyphs accumulate in native staging memory during a frame; {@link #draw}
 * uploads the batch through a ring slot and records one instanced draw.
 */
public final class TextPipeline implements AutoCloseable {
    public static final int ASCII_FLAG = 1;
    public static final int ITALIC_FLAG = 2;

    private static final int PAGE_SIZE = 256;
    private static final int LAYERS = 256;
    private static final int INSTANCE_BYTES = 40;
    /** The F3 overlay plus a full chat history fits; mod GUIs grow it. */
    private static final int START_CAPACITY = 8192;
    private static final long MAX_SLOT_BYTES = 128L << 20;
    /** Ring slots must be 256-aligned for dynamic storage offsets. */
    private static final int METRICS_BYTES = 256 * 4 + 16384 * 4;

    private static final String WGSL = """
        struct Viewport { size: vec2<f32>, pad: vec2<f32> };
        @group(0) @binding(0) var<uniform> viewport: Viewport;
        struct GlyphInstance { pos: vec2<f32>, packed: u32, color: u32, aff0: vec2<f32>, aff1: vec2<f32>, aff2: vec2<f32> };
        struct Glyphs { items: array<GlyphInstance> };
        @group(0) @binding(1) var<storage, read> glyphs: Glyphs;
        struct FontMetrics { char_width: array<i32, 256>, glyph_width: array<u32, 16384> };
        @group(0) @binding(2) var<storage, read> font_metrics: FontMetrics;
        @group(1) @binding(0) var pages_tex: texture_2d_array<f32>;
        @group(1) @binding(1) var pages_sam: sampler;
        @group(1) @binding(2) var ascii_tex: texture_2d<f32>;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) color: vec4<f32>,
            @location(2) @interpolate(flat) layer: u32,
            @location(3) @interpolate(flat) ascii: u32,
        };

        @vertex
        fn vs(@builtin(vertex_index) vertex_index: u32, @builtin(instance_index) instance: u32) -> VOut {
            let corner_map = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let corner = corner_map[vertex_index];
            let g = glyphs.items[instance];
            let c = g.packed & 0xffffu;
            let italic = select(0.0, 1.0, (g.packed & 0x20000u) != 0u);
            var quad_w: f32;
            var uv_w: f32;
            var uv_h: f32;
            var u0: f32;
            var v0: f32;
            var layer = 0u;
            var tex_size = 128.0;
            if (g.packed & 0x10000u) != 0u {
                // renderDefaultChar: 8x8 cells in the standalone 128px ascii texture.
                let w = f32(font_metrics.char_width[c]) - 0.01;
                u0 = f32((c % 16u) * 8u);
                v0 = f32((c / 16u) * 8u);
                quad_w = w - 1.0;
                uv_w = w - 1.0;
                uv_h = 7.99;
            } else {
                tex_size = 256.0;
                // renderUnicodeChar: 16x16 cells in the 256px page; the bounds
                // byte sign-extends like Java's byte, nibbles clip left/right.
                let b = (font_metrics.glyph_width[c >> 2u] >> ((c & 3u) << 3u)) & 0xffu;
                let s = (i32(b) << 24) >> 24;
                let left = f32(s >> 4);
                let right = f32(s & 15) + 1.0;
                u0 = f32((c % 16u) * 16u) + left;
                v0 = f32(((c & 255u) / 16u) * 16u);
                let f4 = right - left - 0.02;
                quad_w = f4 * 0.5;
                uv_w = f4;
                uv_h = 15.98;
                layer = c >> 8u;
            }
            let right_side = corner >= 2u;
            let bottom = corner == 1u || corner == 2u;
            let shear = select(italic, -italic, bottom);
            let local = vec2<f32>(
                g.pos.x + select(0.0, quad_w, right_side) + shear,
                g.pos.y + select(0.0, 7.99, bottom));
            // The captured GL modelview as a 2D affine: GUI text is planar,
            // so z/w never affect x/y. Mods scale/translate text freely.
            let pos = g.aff0 * local.x + g.aff1 * local.y + g.aff2;
            let uv = vec2<f32>(
                (u0 + select(0.0, uv_w, right_side)) / tex_size,
                (v0 + select(0.0, uv_h, bottom)) / tex_size);
            var out: VOut;
            out.clip = vec4<f32>(
                pos.x / viewport.size.x * 2.0 - 1.0,
                1.0 - pos.y / viewport.size.y * 2.0,
                0.0, 1.0);
            out.uv = uv;
            out.layer = layer;
            out.ascii = (g.packed >> 16u) & 1u;
            out.color = vec4<f32>(
                f32(g.color & 0xffu) / 255.0,
                f32((g.color >> 8u) & 0xffu) / 255.0,
                f32((g.color >> 16u) & 0xffu) / 255.0,
                f32((g.color >> 24u) & 0xffu) / 255.0);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            // Both samples are always taken so textureSample stays in uniform
            // control flow; the ascii flag selects. Text fragments are tiny.
            let page_texel = textureSample(pages_tex, pages_sam, input.uv, input.layer);
            let ascii_texel = textureSample(ascii_tex, pages_sam, input.uv);
            return select(page_texel, ascii_texel, input.ascii != 0u) * input.color;
        }
        """;

    private final MemorySegment device;
    private final MemorySegment queue;
    private final Arena arena;
    private final MemorySegment pagesTexture;
    private final MemorySegment pagesView;
    private final MemorySegment asciiTexture;
    private final MemorySegment asciiView;
    private final MemorySegment sampler;
    private final MemorySegment metricsBuffer;
    private final GpuRingBuffer glyphRing;
    private final GpuRingBuffer viewportRing;
    private final MemorySegment shader;
    private final MemorySegment layout0;
    private final MemorySegment layout1;
    private final MemorySegment pipelineLayout;
    private MemorySegment bindGroup0;
    private int capacity = START_CAPACITY;
    private final MemorySegment bindGroup1;
    private final MemorySegment pipeline;
    private final MemorySegment dynamicOffsets;
    private boolean closed;
    private int glyphCount;

    public TextPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        this.arena = arena;

        // Texture array: unicode pages 0..255, ascii at layer 256.
        MemorySegment extent = arena.allocate(WGPUExtent3D.layout()).fill((byte) 0);
        WGPUExtent3D.width(extent, PAGE_SIZE);
        WGPUExtent3D.height(extent, PAGE_SIZE);
        WGPUExtent3D.depthOrArrayLayers(extent, LAYERS);
        MemorySegment textureDescriptor = arena.allocate(WGPUTextureDescriptor.layout()).fill((byte) 0);
        WGPUTextureDescriptor.usage(textureDescriptor, Wgpu.TEXTURE_USAGE_COPY_DST | Wgpu.TEXTURE_USAGE_TEXTURE_BINDING);
        WGPUTextureDescriptor.dimension(textureDescriptor, WebGPU.WGPUTextureDimension_2D());
        WGPUTextureDescriptor.size(textureDescriptor, extent);
        WGPUTextureDescriptor.format(textureDescriptor, WebGPU.WGPUTextureFormat_RGBA8Unorm());
        WGPUTextureDescriptor.mipLevelCount(textureDescriptor, 1);
        WGPUTextureDescriptor.sampleCount(textureDescriptor, 1);
        pagesTexture = Wgpu.require(WebGPU.wgpuDeviceCreateTexture(device, textureDescriptor), "font pages texture");

        // ascii.png is a standalone 128x128 texture: a 257th array layer would
        // exceed the 256-layer limit, and a corner copy complicates UVs.
        MemorySegment asciiExtent = arena.allocate(WGPUExtent3D.layout()).fill((byte) 0);
        WGPUExtent3D.width(asciiExtent, 128);
        WGPUExtent3D.height(asciiExtent, 128);
        WGPUExtent3D.depthOrArrayLayers(asciiExtent, 1);
        MemorySegment asciiDescriptor = arena.allocate(WGPUTextureDescriptor.layout()).fill((byte) 0);
        WGPUTextureDescriptor.usage(asciiDescriptor, Wgpu.TEXTURE_USAGE_COPY_DST | Wgpu.TEXTURE_USAGE_TEXTURE_BINDING);
        WGPUTextureDescriptor.dimension(asciiDescriptor, WebGPU.WGPUTextureDimension_2D());
        WGPUTextureDescriptor.size(asciiDescriptor, asciiExtent);
        WGPUTextureDescriptor.format(asciiDescriptor, WebGPU.WGPUTextureFormat_RGBA8Unorm());
        WGPUTextureDescriptor.mipLevelCount(asciiDescriptor, 1);
        WGPUTextureDescriptor.sampleCount(asciiDescriptor, 1);
        asciiTexture = Wgpu.require(WebGPU.wgpuDeviceCreateTexture(device, asciiDescriptor), "ascii font texture");
        asciiView = Wgpu.require(WebGPU.wgpuTextureCreateView(asciiTexture, MemorySegment.NULL), "ascii font view");

        MemorySegment viewDescriptor = arena.allocate(WGPUTextureViewDescriptor.layout()).fill((byte) 0);
        WGPUTextureViewDescriptor.dimension(viewDescriptor, WebGPU.WGPUTextureViewDimension_2DArray());
        WGPUTextureViewDescriptor.format(viewDescriptor, WebGPU.WGPUTextureFormat_RGBA8Unorm());
        WGPUTextureViewDescriptor.baseMipLevel(viewDescriptor, 0);
        WGPUTextureViewDescriptor.mipLevelCount(viewDescriptor, 1);
        WGPUTextureViewDescriptor.baseArrayLayer(viewDescriptor, 0);
        WGPUTextureViewDescriptor.arrayLayerCount(viewDescriptor, LAYERS);
        pagesView = Wgpu.require(WebGPU.wgpuTextureCreateView(pagesTexture, viewDescriptor), "font pages view");

        MemorySegment samplerDescriptor = arena.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
        WGPUSamplerDescriptor.addressModeU(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.addressModeV(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.addressModeW(samplerDescriptor, WebGPU.WGPUAddressMode_ClampToEdge());
        WGPUSamplerDescriptor.magFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.minFilter(samplerDescriptor, WebGPU.WGPUFilterMode_Nearest());
        WGPUSamplerDescriptor.mipmapFilter(samplerDescriptor, WebGPU.WGPUMipmapFilterMode_Nearest());
        WGPUSamplerDescriptor.maxAnisotropy(samplerDescriptor, (short) 1);
        sampler = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, samplerDescriptor), "font sampler");

        metricsBuffer = createBuffer(METRICS_BYTES, Wgpu.BUFFER_USAGE_STORAGE, "font metrics");

        glyphRing = new GpuRingBuffer(device, queue, arena, START_CAPACITY * INSTANCE_BYTES, 3,
                Wgpu.BUFFER_USAGE_STORAGE, "glyph instances");
        viewportRing = new GpuRingBuffer(device, queue, arena, 256, 3,
                Wgpu.BUFFER_USAGE_UNIFORM, "text viewport");

        shader = createShader();

        // Group 0: viewport uniform + glyph/metrics storage, all vertex-visible.
        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries0 = arena.allocate(entryStride * 3).fill((byte) 0);
        MemorySegment viewportEntry = entries0.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(viewportEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(viewportEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment viewportBuffer = WGPUBindGroupLayoutEntry.buffer(viewportEntry);
        WGPUBufferBindingLayout.type(viewportBuffer, WebGPU.WGPUBufferBindingType_Uniform());
        WGPUBufferBindingLayout.hasDynamicOffset(viewportBuffer, 1);
        WGPUBufferBindingLayout.minBindingSize(viewportBuffer, 16);
        MemorySegment glyphEntry = entries0.asSlice(entryStride, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(glyphEntry, 1);
        WGPUBindGroupLayoutEntry.visibility(glyphEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment glyphBuffer = WGPUBindGroupLayoutEntry.buffer(glyphEntry);
        WGPUBufferBindingLayout.type(glyphBuffer, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        WGPUBufferBindingLayout.hasDynamicOffset(glyphBuffer, 1);
        WGPUBufferBindingLayout.minBindingSize(glyphBuffer, INSTANCE_BYTES);
        MemorySegment metricsEntry = entries0.asSlice(entryStride * 2, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(metricsEntry, 2);
        WGPUBindGroupLayoutEntry.visibility(metricsEntry, Wgpu.SHADER_STAGE_VERTEX);
        MemorySegment metricsBinding = WGPUBindGroupLayoutEntry.buffer(metricsEntry);
        WGPUBufferBindingLayout.type(metricsBinding, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        WGPUBufferBindingLayout.hasDynamicOffset(metricsBinding, 0);
        WGPUBufferBindingLayout.minBindingSize(metricsBinding, METRICS_BYTES);
        MemorySegment layout0Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout0Descriptor, 3);
        WGPUBindGroupLayoutDescriptor.entries(layout0Descriptor, entries0);
        layout0 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout0Descriptor), "text layout0");

        // Group 1: texture array + sampler, fragment-visible.
        MemorySegment entries1 = arena.allocate(entryStride * 3).fill((byte) 0);
        MemorySegment textureEntry = entries1.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(textureEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(textureEntry, Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment textureLayout = WGPUBindGroupLayoutEntry.texture(textureEntry);
        WGPUTextureBindingLayout.sampleType(textureLayout, WebGPU.WGPUTextureSampleType_Float());
        WGPUTextureBindingLayout.viewDimension(textureLayout, WebGPU.WGPUTextureViewDimension_2DArray());
        WGPUTextureBindingLayout.multisampled(textureLayout, 0);
        MemorySegment asciiEntry = entries1.asSlice(entryStride, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(asciiEntry, 2);
        WGPUBindGroupLayoutEntry.visibility(asciiEntry, Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment asciiLayout = WGPUBindGroupLayoutEntry.texture(asciiEntry);
        WGPUTextureBindingLayout.sampleType(asciiLayout, WebGPU.WGPUTextureSampleType_Float());
        WGPUTextureBindingLayout.viewDimension(asciiLayout, WebGPU.WGPUTextureViewDimension_2D());
        WGPUTextureBindingLayout.multisampled(asciiLayout, 0);
        MemorySegment samplerEntry = entries1.asSlice(entryStride * 2, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(samplerEntry, 1);
        WGPUBindGroupLayoutEntry.visibility(samplerEntry, Wgpu.SHADER_STAGE_FRAGMENT);
        WGPUSamplerBindingLayout.type(WGPUBindGroupLayoutEntry.sampler(samplerEntry),
                WebGPU.WGPUSamplerBindingType_Filtering());
        MemorySegment layout1Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout1Descriptor, 3);
        WGPUBindGroupLayoutDescriptor.entries(layout1Descriptor, entries1);
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "text layout1");

        MemorySegment layouts = arena.allocate(WebGPU.C_POINTER.byteSize() * 2);
        layouts.set(WebGPU.C_POINTER, 0, layout0);
        layouts.set(WebGPU.C_POINTER, WebGPU.C_POINTER.byteSize(), layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "text pipeline layout");

        bindGroup0 = createGroup0();

        long bindStride = WGPUBindGroupEntry.layout().byteSize();
        MemorySegment bindings1 = arena.allocate(bindStride * 3).fill((byte) 0);
        MemorySegment pagesBinding = bindings1.asSlice(0, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(pagesBinding, 0);
        WGPUBindGroupEntry.textureView(pagesBinding, pagesView);
        MemorySegment samplerBinding = bindings1.asSlice(bindStride, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(samplerBinding, 1);
        WGPUBindGroupEntry.sampler(samplerBinding, sampler);
        MemorySegment asciiBinding = bindings1.asSlice(bindStride * 2, WGPUBindGroupEntry.layout());
        WGPUBindGroupEntry.binding(asciiBinding, 2);
        WGPUBindGroupEntry.textureView(asciiBinding, asciiView);
        MemorySegment bindGroup1Descriptor = arena.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupDescriptor.layout(bindGroup1Descriptor, layout1);
        WGPUBindGroupDescriptor.entryCount(bindGroup1Descriptor, 3);
        WGPUBindGroupDescriptor.entries(bindGroup1Descriptor, bindings1);
        bindGroup1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroup1Descriptor), "text bind group1");

        pipeline = createPipeline(surfaceFormat);
        dynamicOffsets = arena.allocate(8, 4);
    }

    private MemorySegment createBuffer(long size, long usage, String name) {
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
        WGPUBufferDescriptor.size(descriptor, size);
        WGPUBufferDescriptor.mappedAtCreation(descriptor, 0);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "text shader");
    }

    private MemorySegment createPipeline(int surfaceFormat) {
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
        return Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "text pipeline");
    }

    /** Uploads font metrics: {@code charWidth[256]} then {@code glyphWidth[65536]}
     * packed four bytes per little-endian u32, matching the shader layout. */
    public void uploadMetrics(int[] charWidth, byte[] glyphWidth) {
        if (charWidth.length < 256 || glyphWidth.length < 65536) {
            throw new IllegalArgumentException("incomplete font metrics");
        }
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment data = scratch.allocate(METRICS_BYTES, 4);
            MemorySegment.copy(charWidth, 0, data, ValueLayout.JAVA_INT, 0L, 256);
            for (int word = 0; word < 16384; word++) {
                int at = word * 4;
                int packed = (glyphWidth[at] & 0xff) | (glyphWidth[at + 1] & 0xff) << 8
                        | (glyphWidth[at + 2] & 0xff) << 16 | (glyphWidth[at + 3] & 0xff) << 24;
                data.set(ValueLayout.JAVA_INT, 1024L + word * 4L, packed);
            }
            WebGPU.wgpuQueueWriteBuffer(queue, metricsBuffer, 0, data, METRICS_BYTES);
        }
    }

    /** Writes one RGBA pixel region into a texture-array layer. {@code rgba} must
     * be width*height*4 bytes with rows exactly width*4 apart; the write is padded
     * to wgpu's 256-byte row alignment internally. */
    private void writeTexture(MemorySegment texture, int layer, int x, int y,
            int width, int height, byte[] rgba) {
        if (rgba.length != width * height * 4) {
            throw new IllegalArgumentException("rgba length " + rgba.length + " != " + width * height * 4);
        }
        int stride = width * 4;
        int paddedStride = (stride + 255) & ~255;
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment pixels = scratch.allocate((long) paddedStride * height);
            if (paddedStride == stride) {
                MemorySegment.copy(rgba, 0, pixels, ValueLayout.JAVA_BYTE, 0L, rgba.length);
            } else {
                for (int row = 0; row < height; row++) {
                    MemorySegment.copy(rgba, row * stride, pixels, ValueLayout.JAVA_BYTE,
                            (long) row * paddedStride, stride);
                }
            }
            MemorySegment destination = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(destination, texture);
            WGPUTexelCopyTextureInfo.mipLevel(destination, 0);
            WGPUTexelCopyTextureInfo.aspect(destination, WebGPU.WGPUTextureAspect_All());
            MemorySegment origin = scratch.allocate(WGPUOrigin3D.layout()).fill((byte) 0);
            WGPUOrigin3D.x(origin, x);
            WGPUOrigin3D.y(origin, y);
            WGPUOrigin3D.z(origin, layer);
            WGPUTexelCopyTextureInfo.origin(destination, origin);
            MemorySegment dataLayout = scratch.allocate(WGPUTexelCopyBufferLayout.layout()).fill((byte) 0);
            WGPUTexelCopyBufferLayout.offset(dataLayout, 0);
            WGPUTexelCopyBufferLayout.bytesPerRow(dataLayout, paddedStride);
            WGPUTexelCopyBufferLayout.rowsPerImage(dataLayout, height);
            MemorySegment extent = scratch.allocate(WGPUExtent3D.layout()).fill((byte) 0);
            WGPUExtent3D.width(extent, width);
            WGPUExtent3D.height(extent, height);
            WGPUExtent3D.depthOrArrayLayers(extent, 1);
            WebGPU.wgpuQueueWriteTexture(queue, destination, pixels, (long) paddedStride * height,
                    dataLayout, extent);
        }
    }

    /** ascii.png into its standalone 128x128 texture. */
    public void uploadAscii(byte[] rgba128) {
        writeTexture(asciiTexture, 0, 0, 0, 128, 128, rgba128);
    }

    public void uploadUnicodePage(int page, byte[] rgba256) {
        if (page < 0 || page >= LAYERS) {
            throw new IllegalArgumentException("page=" + page);
        }
        writeTexture(pagesTexture, page, 0, 0, PAGE_SIZE, PAGE_SIZE, rgba256);
    }

    /** Starts a frame batch. Glyphs emitted before the first begin are dropped. */
    private MemorySegment createGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            // Bind groups: static bindings; viewport/glyph slots go through dynamic offsets.
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings0 = scratch.allocate(bindStride * 3).fill((byte) 0);
            MemorySegment viewportBinding = bindings0.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(viewportBinding, 0);
            WGPUBindGroupEntry.buffer(viewportBinding, viewportRing.buffer());
            WGPUBindGroupEntry.offset(viewportBinding, 0);
            WGPUBindGroupEntry.size(viewportBinding, 16);
            MemorySegment glyphBinding = bindings0.asSlice(bindStride, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(glyphBinding, 1);
            WGPUBindGroupEntry.buffer(glyphBinding, glyphRing.buffer());
            WGPUBindGroupEntry.offset(glyphBinding, 0);
            WGPUBindGroupEntry.size(glyphBinding, glyphRing.slotBytes());
            MemorySegment metricsGroupBinding = bindings0.asSlice(bindStride * 2, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(metricsGroupBinding, 2);
            WGPUBindGroupEntry.buffer(metricsGroupBinding, metricsBuffer);
            WGPUBindGroupEntry.offset(metricsGroupBinding, 0);
            WGPUBindGroupEntry.size(metricsGroupBinding, METRICS_BYTES);
            MemorySegment bindGroup0Descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(bindGroup0Descriptor, layout0);
            WGPUBindGroupDescriptor.entryCount(bindGroup0Descriptor, 3);
            WGPUBindGroupDescriptor.entries(bindGroup0Descriptor, bindings0);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroup0Descriptor), "text bind group0");
        }
    }

    /** Doubles the per-frame batch when a frame fills it (bounded by the
     * binding limit); staged instances survive and the bind group is rebuilt. */
    private boolean grow() {
        int next = capacity * 2;
        if (!glyphRing.ensure((long) next * INSTANCE_BYTES, MAX_SLOT_BYTES)) {
            return false;
        }
        capacity = next;
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        bindGroup0 = createGroup0();
        return true;
    }

    public void beginFrame() {
        glyphCount = 0;
    }

    /** Queues one glyph. {@code packed} is the char in bits 0..15, flags
     * ({@link #ASCII_FLAG}/{@link #ITALIC_FLAG}) in bits 16..17. {@code rgba}
     * packs r in bits 0..7 through a in bits 24..31. The affine is the 2D part
     * of the modelview the glyph was emitted under: columns (x-scale, y-shear),
     * (x-shear, y-scale), (x-translate, y-translate). */
    public void glyph(float x, float y, int packed, int rgba,
            float a0, float a1, float a2, float a3, float a4, float a5) {
        if (glyphCount >= capacity && !grow()) {
            return;
        }
        long at = (long) glyphCount * INSTANCE_BYTES;
        MemorySegment staging = glyphRing.staging();
        staging.set(ValueLayout.JAVA_FLOAT, at, x);
        staging.set(ValueLayout.JAVA_FLOAT, at + 4, y);
        staging.set(ValueLayout.JAVA_INT, at + 8, packed);
        staging.set(ValueLayout.JAVA_INT, at + 12, rgba);
        staging.set(ValueLayout.JAVA_FLOAT, at + 16, a0);
        staging.set(ValueLayout.JAVA_FLOAT, at + 20, a1);
        staging.set(ValueLayout.JAVA_FLOAT, at + 24, a2);
        staging.set(ValueLayout.JAVA_FLOAT, at + 28, a3);
        staging.set(ValueLayout.JAVA_FLOAT, at + 32, a4);
        staging.set(ValueLayout.JAVA_FLOAT, at + 36, a5);
        glyphCount++;
    }

    public int glyphCount() {
        return glyphCount;
    }

    /** Uploads the batch and viewport once per frame, returning the ring
     * offsets packed for {@link #draw} (viewport in the high word). */
    public long upload(float width, float height) {
        MemorySegment viewportStaging = viewportRing.staging();
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 0, width);
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 4, height);
        long viewportOffset = viewportRing.uploadNext(16);
        long glyphOffset = glyphRing.uploadNext((long) glyphCount * INSTANCE_BYTES);
        return viewportOffset << 32 | (glyphOffset & 0xffffffffL);
    }

    /** Records one instanced draw of {@code count} glyphs starting at
     * {@code firstInstance}; the op sequencer uses sub-ranges to interleave
     * glyph and rect runs in emission order. Must be inside the render pass. */
    public void draw(MemorySegment pass, long packed, int firstInstance, int count) {
        if (count == 0) {
            return;
        }
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipeline);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) (packed >>> 32));
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) packed);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup0, 2, dynamicOffsets);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, bindGroup1, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 6, count, 0, firstInstance);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        WebGPU.wgpuRenderPipelineRelease(pipeline);
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        WebGPU.wgpuBindGroupRelease(bindGroup1);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout0);
        WebGPU.wgpuBindGroupLayoutRelease(layout1);
        WebGPU.wgpuShaderModuleRelease(shader);
        viewportRing.close();
        glyphRing.close();
        WebGPU.wgpuBufferDestroy(metricsBuffer);
        WebGPU.wgpuBufferRelease(metricsBuffer);
        WebGPU.wgpuSamplerRelease(sampler);
        WebGPU.wgpuTextureViewRelease(pagesView);
        WebGPU.wgpuTextureDestroy(pagesTexture);
        WebGPU.wgpuTextureRelease(pagesTexture);
        WebGPU.wgpuTextureViewRelease(asciiView);
        WebGPU.wgpuTextureDestroy(asciiTexture);
        WebGPU.wgpuTextureRelease(asciiTexture);
    }
}
