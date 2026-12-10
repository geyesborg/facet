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
import java.util.Map;
import java.util.TreeMap;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;

/**
 * Java-owned terrain: vanilla's compiled chunk-layer vertices (BLOCK format, 28 bytes:
 * pos f32x3, color u8x4, uv f32x2, lightmap s16x2) live unconverted in one persistent
 * storage arena, uploaded once per chunk compile and pulled by the vertex shader —
 * no per-frame re-upload, no CPU format conversion, one bind group for the whole
 * world. Each visible chunk layer is one draw whose instance index selects its
 * record (arena base + camera-relative chunk offset). Quads expand to triangles in
 * the shader.
 */
public final class TerrainPipeline implements AutoCloseable {
    /** First arena size. The arena grows by doubling (GPU-side copy) up to the
     * device's storage-binding limit; only past that limit does a second page
     * appear, each page with its own group-0 bind group. */
    private static final long INITIAL_BYTES = 256L << 20;
    private static final int MAX_PAGES = 16;
    /** DrawIndexedIndirect arguments: index count, instance count, first
     * index, base vertex, first instance. */
    private static final int INDIRECT_BYTES = 20;
    private static final int CAMERA_BYTES = 160;
    /** Section layers can split into a few draws each (facing groups). */
    private static final int MAX_DRAWS = 65536;
    private static final int DRAW_BYTES = 32;
    private static final int VERTEX_BYTES = 28;

    private static final String WGSL = """
        struct Camera {
            mvp: mat4x4<f32>,
            mv: mat4x4<f32>,
            // x start, y end, z density, w mode (0 off, 1 linear, 2 exp, 3 exp2)
            fog: vec4<f32>,
            // rgb colour, a = 1 for radial distance, 0 for eye-plane depth
            fog_color: vec4<f32>,
        };
        @group(0) @binding(0) var<uniform> cam: Camera;
        // layer: BlockRenderLayer ordinal (0 solid, 1 cutout mipped, 2 cutout, 3 translucent)
        struct Draw { offset: vec3<f32>, base: u32, layer: u32, pad0: u32, pad1: u32, pad2: u32 };
        @group(0) @binding(1) var<storage, read> draws: array<Draw>;
        @group(0) @binding(2) var<storage, read> words: array<u32>;
        @group(1) @binding(0) var atlas: texture_2d<f32>;
        @group(1) @binding(1) var atlas_sam: sampler;
        @group(1) @binding(2) var light: texture_2d<f32>;
        @group(1) @binding(3) var light_sam: sampler;

        struct VOut {
            @builtin(position) clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) luv: vec2<f32>,
            @location(2) color: vec4<f32>,
            @location(3) fog_dist: f32,
            @location(4) @interpolate(flat) layer: u32,
        };

        @vertex
        fn vs(@builtin(vertex_index) vi: u32, @builtin(instance_index) ii: u32) -> VOut {
            // Indexed: vi is the quad corner's own number (4 per quad), so the
            // GPU shades four vertices per quad and reuses two of them, where
            // the unindexed expansion shaded six.
            let d = draws[ii];
            let w = d.base + vi * 7u;
            let p = vec3<f32>(bitcast<f32>(words[w]), bitcast<f32>(words[w + 1u]),
                    bitcast<f32>(words[w + 2u])) + d.offset;
            var out: VOut;
            out.clip = cam.mvp * vec4<f32>(p, 1.0);
            let eye = (cam.mv * vec4<f32>(p, 1.0)).xyz;
            out.fog_dist = select(abs(eye.z), length(eye), cam.fog_color.a > 0.5);
            // GL NDC z is [-w, w]; wgpu's is [0, w].
            out.clip.z = (out.clip.z + out.clip.w) * 0.5;
            out.color = unpack4x8unorm(words[w + 3u]);
            out.layer = d.layer;
            out.uv = vec2<f32>(bitcast<f32>(words[w + 4u]), bitcast<f32>(words[w + 5u]));
            // Vanilla's lightmap texture matrix: (st + 8) / 256.
            let lm = words[w + 6u];
            out.luv = (vec2<f32>(f32(lm & 0xffffu), f32(lm >> 16u)) + vec2<f32>(8.0)) / 256.0;
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            // Vanilla draws CUTOUT with the atlas's mipmaps off (setBlurMipmap(false,
            // false)); every other layer samples the mip chain.
            let mipped = textureSample(atlas, atlas_sam, input.uv);
            let base = textureSampleLevel(atlas, atlas_sam, input.uv, 0.0);
            let t = select(mipped, base, input.layer == 2u);
            let l = textureSample(light, light_sam, input.luv);
            let c = t * input.color;
            // Alpha test GREATER 0.1 on the cutout and translucent layers; vanilla
            // disables it for SOLID.
            if (input.layer != 0u && c.a <= 0.1) {
                discard;
            }
            var rgb = c.rgb * l.rgb;
            // Fixed-function fog, same formulas as GL (fog factor = visibility).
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

        // The SOLID layer: vanilla draws it without the alpha test, so nothing
        // is discarded and the GPU can reject hidden pixels on depth before
        // shading them. (A shader that can discard, like fs above, has to be
        // run for every covered pixel first.) One atlas sample: SOLID always
        // uses the mip chain.
        @fragment
        fn fs_solid(input: VOut) -> @location(0) vec4<f32> {
            let t = textureSample(atlas, atlas_sam, input.uv);
            let l = textureSample(light, light_sam, input.luv);
            let c = t * input.color;
            var rgb = c.rgb * l.rgb;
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
    private final java.util.ArrayList<MemorySegment> pages = new java.util.ArrayList<>();
    private final java.util.ArrayList<MemorySegment> pageGroups = new java.util.ArrayList<>();
    private final java.util.ArrayList<TreeMap<Long, Long>> pageFree = new java.util.ArrayList<>();
    private final java.util.ArrayList<Long> pageSize = new java.util.ArrayList<>();
    private final long pageCap;
    private final boolean indirect;
    private final MemorySegment indirectBuffer;
    private final MemorySegment indirectStaging;
    private final MemorySegment sortedStaging;
    private final int[] sortedPage = new int[MAX_DRAWS];
    private long grows;
    private final MemorySegment layout0;
    private final MemorySegment drawBuffer;
    private final MemorySegment cameraBuffer;
    private final MemorySegment layout1;
    private final MemorySegment pipeline;
    private final MemorySegment translucentPipeline;
    /** SOLID layer: no discard, one atlas sample. */
    private final MemorySegment solidPipeline;
    /** Measurement switch: false draws SOLID through the cutout shader. */
    public static boolean solidShader = true;
    private final MemorySegment atlasSampler;
    private final MemorySegment lightSampler;
    private final MemorySegment drawStaging;
    private final MemorySegment cameraStaging;

    /** glBufferId -> (page << 59 | byte offset << 27 | vertex count); see {@link #pack}. */
    private final Int2LongOpenHashMap chunks = new Int2LongOpenHashMap();

    private MemorySegment group1 = MemorySegment.NULL;
    private MemorySegment group1Atlas = MemorySegment.NULL;
    private MemorySegment group1Light = MemorySegment.NULL;
    private final int[] drawVerts = new int[MAX_DRAWS];
    private final int[] drawPage = new int[MAX_DRAWS];
    private int drawCount;
    private long overflowed;
    private boolean closed;

    public TerrainPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat,
            GpuCapabilities caps) {
        this.device = device;
        pageCap = caps.storageBindingLimit();
        indirect = caps.enabled(GpuCapabilities.Feature.MULTI_DRAW_INDIRECT);
        this.queue = queue;
        this.arena = arena;
        chunks.defaultReturnValue(-1L);
        stamp++;
        drawBuffer = buffer((long) MAX_DRAWS * DRAW_BYTES, Wgpu.BUFFER_USAGE_STORAGE, "terrain draws");
        cameraBuffer = buffer(CAMERA_BYTES, Wgpu.BUFFER_USAGE_UNIFORM, "terrain camera");
        drawStaging = arena.allocate((long) MAX_DRAWS * DRAW_BYTES, 16);
        cameraStaging = arena.allocate(CAMERA_BYTES, 16);
        sortedStaging = arena.allocate((long) MAX_DRAWS * DRAW_BYTES, 16);
        indirectStaging = arena.allocate((long) MAX_DRAWS * INDIRECT_BYTES, 16);
        indirectBuffer = indirect ? buffer((long) MAX_DRAWS * INDIRECT_BYTES, Wgpu.BUFFER_USAGE_INDIRECT,
                "terrain indirect") : MemorySegment.NULL;

        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries0 = arena.allocate(entryStride * 3).fill((byte) 0);
        MemorySegment cameraEntry = entries0.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(cameraEntry, 0);
        // Vertex (matrices) and fragment (fog) both read the camera block.
        WGPUBindGroupLayoutEntry.visibility(cameraEntry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
        WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(cameraEntry), WebGPU.WGPUBufferBindingType_Uniform());
        for (int i = 1; i <= 2; i++) {
            MemorySegment entry = entries0.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(entry, i);
            WGPUBindGroupLayoutEntry.visibility(entry, Wgpu.SHADER_STAGE_VERTEX);
            WGPUBufferBindingLayout.type(WGPUBindGroupLayoutEntry.buffer(entry),
                    WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
        }
        MemorySegment layout0Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout0Descriptor, 3);
        WGPUBindGroupLayoutDescriptor.entries(layout0Descriptor, entries0);
        layout0 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout0Descriptor),
                "terrain layout0");

        MemorySegment entries1 = arena.allocate(entryStride * 4).fill((byte) 0);
        for (int i = 0; i < 4; i++) {
            MemorySegment entry = entries1.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(entry, i);
            WGPUBindGroupLayoutEntry.visibility(entry, Wgpu.SHADER_STAGE_FRAGMENT);
            if ((i & 1) == 0) {
                MemorySegment texture = WGPUBindGroupLayoutEntry.texture(entry);
                WGPUTextureBindingLayout.sampleType(texture, WebGPU.WGPUTextureSampleType_Float());
                WGPUTextureBindingLayout.viewDimension(texture, WebGPU.WGPUTextureViewDimension_2D());
            } else {
                WGPUSamplerBindingLayout.type(WGPUBindGroupLayoutEntry.sampler(entry),
                        WebGPU.WGPUSamplerBindingType_Filtering());
            }
        }
        MemorySegment layout1Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout1Descriptor, 4);
        WGPUBindGroupLayoutDescriptor.entries(layout1Descriptor, entries1);
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "terrain layout1");

        MemorySegment layouts = arena.allocate(16);
        layouts.set(ValueLayout.ADDRESS, 0, layout0);
        layouts.set(ValueLayout.ADDRESS, 8, layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        MemorySegment pipelineLayout = Wgpu.require(
                WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor), "terrain pipeline layout");

        // Vanilla's block atlas: GL_NEAREST_MIPMAP_LINEAR / GL_NEAREST.
        atlasSampler = sampler(false, false, true);
        lightSampler = sampler(true, true, false);

        MemorySegment shader = createShader();
        MemorySegment vertex = arena.allocate(WGPUVertexState.layout()).fill((byte) 0);
        WGPUVertexState.module(vertex, shader);
        WGPUVertexState.entryPoint(vertex, Wgpu.stringView(arena, "vs"));
        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, surfaceFormat);
        WGPUColorTargetState.writeMask(target, 0xFL);
        MemorySegment fragment = arena.allocate(WGPUFragmentState.layout()).fill((byte) 0);
        WGPUFragmentState.module(fragment, shader);
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs"));
        WGPUFragmentState.targetCount(fragment, 1);
        WGPUFragmentState.targets(fragment, target);
        MemorySegment primitive = arena.allocate(WGPUPrimitiveState.layout()).fill((byte) 0);
        WGPUPrimitiveState.topology(primitive, WebGPU.WGPUPrimitiveTopology_TriangleList());
        WGPUPrimitiveState.frontFace(primitive, WebGPU.WGPUFrontFace_CCW());
        // Vanilla draws terrain with back-face culling (GL_BACK, CCW front).
        WGPUPrimitiveState.cullMode(primitive, WebGPU.WGPUCullMode_Back());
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
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs_solid"));
        solidPipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor),
                "terrain solid pipeline");
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs"));
        pipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), "terrain pipeline");
        // TRANSLUCENT: vanilla blends SRC_ALPHA/ONE_MINUS_SRC_ALPHA and keeps depth writes on.
        MemorySegment blend = arena.allocate(com.rustvulkan.wgpu.WGPUBlendState.layout()).fill((byte) 0);
        for (MemorySegment component : new MemorySegment[] { com.rustvulkan.wgpu.WGPUBlendState.color(blend),
                com.rustvulkan.wgpu.WGPUBlendState.alpha(blend) }) {
            com.rustvulkan.wgpu.WGPUBlendComponent.operation(component, WebGPU.WGPUBlendOperation_Add());
            com.rustvulkan.wgpu.WGPUBlendComponent.srcFactor(component, WebGPU.WGPUBlendFactor_SrcAlpha());
            com.rustvulkan.wgpu.WGPUBlendComponent.dstFactor(component, WebGPU.WGPUBlendFactor_OneMinusSrcAlpha());
        }
        WGPUColorTargetState.blend(target, blend);
        translucentPipeline = Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor),
                "terrain translucent pipeline");
    }

    private MemorySegment buffer(long size, long usage, String name) {
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
        WGPUBufferDescriptor.size(descriptor, size);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
    }

    /** Adds an arena page and its group-0 bind group; false at the page cap. */
    private boolean addPage(long minBytes) {
        if (pages.size() >= MAX_PAGES || minBytes > pageCap) {
            return false;
        }
        long size = Math.min(pageCap, Math.max(INITIAL_BYTES, minBytes));
        pages.add(buffer(size, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_SRC, "terrain arena page"));
        pageGroups.add(group0(pages.getLast(), size));
        pageSize.add(size);
        TreeMap<Long, Long> free = new TreeMap<>();
        free.put(0L, size);
        pageFree.add(free);
        return true;
    }

    /** Doubles a page in place: new buffer, GPU copy of the old contents (submitted
     * now, so it orders before any later write), new bind group. Offsets stay valid. */
    private boolean grow(int page, long minExtra) {
        long old = pageSize.get(page);
        long size = Math.min(pageCap, Math.max(old * 2, old + minExtra));
        if (size - old < minExtra) {
            return false;
        }
        MemorySegment bigger = buffer(size, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_SRC,
                "terrain arena page");
        MemorySegment encoder = WebGPU.wgpuDeviceCreateCommandEncoder(device, MemorySegment.NULL);
        WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder, pages.get(page), 0, bigger, 0, old);
        MemorySegment commands = WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment list = scratch.allocate(ValueLayout.ADDRESS);
            list.set(ValueLayout.ADDRESS, 0, commands);
            WebGPU.wgpuQueueSubmit(queue, 1, list);
        }
        WebGPU.wgpuCommandBufferRelease(commands);
        WebGPU.wgpuCommandEncoderRelease(encoder);
        // Released, not destroyed: a submitted frame may still read the old page.
        WebGPU.wgpuBufferRelease(pages.get(page));
        WebGPU.wgpuBindGroupRelease(pageGroups.get(page));
        pages.set(page, bigger);
        pageGroups.set(page, group0(bigger, size));
        pageSize.set(page, size);
        freeRange(pageFree.get(page), old, size - old);
        grows++;
        return true;
    }

    private MemorySegment group0(MemorySegment page, long size) {
        long bindStride = WGPUBindGroupEntry.layout().byteSize();
        MemorySegment bindings = arena.allocate(bindStride * 3).fill((byte) 0);
        bindBuffer(bindings.asSlice(0, WGPUBindGroupEntry.layout()), 0, cameraBuffer, CAMERA_BYTES);
        bindBuffer(bindings.asSlice(bindStride, WGPUBindGroupEntry.layout()), 1, drawBuffer,
                (long) MAX_DRAWS * DRAW_BYTES);
        bindBuffer(bindings.asSlice(bindStride * 2, WGPUBindGroupEntry.layout()), 2, page, size);
        MemorySegment descriptor = arena.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupDescriptor.layout(descriptor, layout0);
        WGPUBindGroupDescriptor.entryCount(descriptor, 3);
        WGPUBindGroupDescriptor.entries(descriptor, bindings);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "terrain group0");
    }

    private static long pack(int page, long offset, int vertexCount) {
        return (long) page << 59 | offset << 27 | vertexCount;
    }

    private static int page(long entry) {
        return (int) (entry >>> 59);
    }

    private static long offset(long entry) {
        return (entry >>> 27) & 0xffffffffL;
    }

    private static int vertices(long entry) {
        return (int) (entry & 0x7ffffff);
    }

    private static void bindBuffer(MemorySegment entry, int binding, MemorySegment buffer, long size) {
        WGPUBindGroupEntry.binding(entry, binding);
        WGPUBindGroupEntry.buffer(entry, buffer);
        WGPUBindGroupEntry.offset(entry, 0);
        WGPUBindGroupEntry.size(entry, size);
    }

    private MemorySegment sampler(boolean linear, boolean clamp, boolean mipmaps) {
        MemorySegment descriptor = arena.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
        int address = clamp ? WebGPU.WGPUAddressMode_ClampToEdge() : WebGPU.WGPUAddressMode_Repeat();
        WGPUSamplerDescriptor.addressModeU(descriptor, address);
        WGPUSamplerDescriptor.addressModeV(descriptor, address);
        WGPUSamplerDescriptor.addressModeW(descriptor, address);
        int filter = linear ? WebGPU.WGPUFilterMode_Linear() : WebGPU.WGPUFilterMode_Nearest();
        WGPUSamplerDescriptor.magFilter(descriptor, filter);
        WGPUSamplerDescriptor.minFilter(descriptor, filter);
        WGPUSamplerDescriptor.mipmapFilter(descriptor, mipmaps ? WebGPU.WGPUMipmapFilterMode_Linear()
                : WebGPU.WGPUMipmapFilterMode_Nearest());
        WGPUSamplerDescriptor.lodMaxClamp(descriptor, mipmaps ? 32 : 0);
        WGPUSamplerDescriptor.maxAnisotropy(descriptor, (short) 1);
        return Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, descriptor), "terrain sampler");
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        WGPUChainedStruct.sType(WGPUShaderSourceWGSL.chain(wgsl), WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment descriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(descriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, descriptor), "terrain shader");
    }

    /** One chunk layer's compiled vertices (a vanilla VBO upload). Replaces the
     * buffer's previous contents; empty uploads just free. */
    public void upload(int glBuffer, MemorySegment vertices, int vertexCount) {
        upload(glBuffer, vertices, vertexCount, false);
    }

    private static final boolean FACING =
            !"false".equalsIgnoreCase(System.getProperty("rustvulkan.gpu.facing"));
    /** Below this many quads a layer is one draw: splitting it saves less
     * than the extra draws cost. */
    private static final int FACING_MIN_QUADS = 96;
    private static final int GROUPS = 7;
    private static final int QUAD_BYTES = VERTEX_BYTES * 4;
    /** glBufferId -> quads per facing group, for layers stored sorted:
     * normals -X, +X, -Y, +Y, -Z, +Z, then everything else. */
    private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<int[]> facing =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    private MemorySegment sortScratch = MemorySegment.NULL;
    private byte[] sortGroup = new byte[1024];

    /** Facing groups of a sorted layer, or null. */
    public int[] groups(int glBuffer) {
        return facing.get(glBuffer);
    }

    /** Copies the quads into scratch memory grouped by facing (stable inside
     * a group) and returns the group sizes; null when not worth it. A quad is
     * in an axis group only when all four corners share that coordinate, it
     * lies within the section's 0..16 box on that axis, and its winding gives
     * the normal a definite sign: then "the camera is on its front side" can
     * be decided per section from the camera position alone. Anything else
     * (slanted, degenerate, outside the box) goes to the last group, which is
     * always drawn. */
    private int[] sortByFacing(MemorySegment vertices, int vertexCount) {
        if (!FACING || (vertexCount & 3) != 0 || vertexCount / 4 < FACING_MIN_QUADS) {
            return null;
        }
        int quads = vertexCount / 4;
        if (sortGroup.length < quads) {
            sortGroup = new byte[Integer.highestOneBit(quads - 1) << 1];
        }
        long bytes = (long) quads * QUAD_BYTES;
        if (sortScratch.byteSize() < bytes) {
            sortScratch = Arena.ofAuto().allocate(Long.highestOneBit(bytes - 1) << 1, 16);
        }
        int[] counts = new int[GROUPS];
        byte[] group = sortGroup;
        ValueLayout.OfFloat f = ValueLayout.JAVA_FLOAT_UNALIGNED;
        for (int q = 0; q < quads; q++) {
            long at = (long) q * QUAD_BYTES;
            float x0 = vertices.get(f, at);
            float y0 = vertices.get(f, at + 4);
            float z0 = vertices.get(f, at + 8);
            float x1 = vertices.get(f, at + VERTEX_BYTES);
            float y1 = vertices.get(f, at + VERTEX_BYTES + 4);
            float z1 = vertices.get(f, at + VERTEX_BYTES + 8);
            float x2 = vertices.get(f, at + 2 * VERTEX_BYTES);
            float y2 = vertices.get(f, at + 2 * VERTEX_BYTES + 4);
            float z2 = vertices.get(f, at + 2 * VERTEX_BYTES + 8);
            float x3 = vertices.get(f, at + 3 * VERTEX_BYTES);
            float y3 = vertices.get(f, at + 3 * VERTEX_BYTES + 4);
            float z3 = vertices.get(f, at + 3 * VERTEX_BYTES + 8);
            // Diagonal cross product: the normal of a planar quad, by winding.
            float ax = x2 - x0;
            float ay = y2 - y0;
            float az = z2 - z0;
            float bx = x3 - x1;
            float by = y3 - y1;
            float bz = z3 - z1;
            int g = 6;
            if (x0 == x1 && x0 == x2 && x0 == x3 && x0 >= 0f && x0 <= 16f) {
                float n = ay * bz - az * by;
                g = n < 0f ? 0 : n > 0f ? 1 : 6;
            } else if (y0 == y1 && y0 == y2 && y0 == y3 && y0 >= 0f && y0 <= 16f) {
                float n = az * bx - ax * bz;
                g = n < 0f ? 2 : n > 0f ? 3 : 6;
            } else if (z0 == z1 && z0 == z2 && z0 == z3 && z0 >= 0f && z0 <= 16f) {
                float n = ax * by - ay * bx;
                g = n < 0f ? 4 : n > 0f ? 5 : 6;
            }
            group[q] = (byte) g;
            counts[g]++;
        }
        long[] cursor = new long[GROUPS];
        long run = 0;
        for (int g = 0; g < GROUPS; g++) {
            cursor[g] = run;
            run += (long) counts[g] * QUAD_BYTES;
        }
        for (int q = 0; q < quads; q++) {
            int g = group[q];
            MemorySegment.copy(vertices, (long) q * QUAD_BYTES, sortScratch, cursor[g], QUAD_BYTES);
            cursor[g] += QUAD_BYTES;
        }
        return counts;
    }

    public void upload(int glBuffer, MemorySegment vertices, int vertexCount, boolean opaqueChunkLayer) {
        release(glBuffer);
        long bytes = (long) vertexCount * VERTEX_BYTES;
        if (vertexCount <= 0 || bytes > vertices.byteSize()) {
            return;
        }
        int[] groups = opaqueChunkLayer ? sortByFacing(vertices, vertexCount) : null;
        if (groups != null) {
            vertices = sortScratch;
        }
        if (bytes > pageCap || vertexCount > 0x7ffffff) {
            overflowed++;
            return;
        }
        int page = 0;
        long offset = -1;
        for (; page < pages.size(); page++) {
            offset = allocate(pageFree.get(page), bytes);
            if (offset >= 0) {
                break;
            }
        }
        if (offset < 0) {
            // Grow the last page first (one binding keeps multi-draw possible);
            // only a full-size page makes a new one.
            int last = pages.size() - 1;
            if (last >= 0 && grow(last, bytes)) {
                page = last;
            } else if (addPage(bytes)) {
                page = pages.size() - 1;
            } else {
                overflowed++;
                return;
            }
            offset = allocate(pageFree.get(page), bytes);
        }
        WebGPU.wgpuQueueWriteBuffer(queue, pages.get(page), offset, vertices, bytes);
        chunks.put(glBuffer, pack(page, offset, vertexCount));
        if (groups != null) {
            facing.put(glBuffer, groups);
        }
        stamp++;
    }

    public void release(int glBuffer) {
        long entry = chunks.remove(glBuffer);
        if (entry >= 0) {
            facing.remove(glBuffer);
            stamp++;
            freeRange(pageFree.get(page(entry)), offset(entry), (long) vertices(entry) * VERTEX_BYTES);
        }
    }

    /** GPU-mesher direct output: same arena allocation as {@link #upload}, but
     * the bytes come from a device-local staging buffer instead of the CPU.
     * The copy is encoded in its own one-off submit; the source stays valid
     * because the producer released its reference only after encoding. */
    public void uploadGpu(int glBuffer, MemorySegment srcBuffer, long srcOffset, int vertexCount) {
        release(glBuffer);
        long bytes = (long) vertexCount * VERTEX_BYTES;
        if (vertexCount <= 0) {
            return;
        }
        if (bytes > pageCap || vertexCount > 0x7ffffff) {
            overflowed++;
            return;
        }
        int page = 0;
        long offset = -1;
        for (; page < pages.size(); page++) {
            offset = allocate(pageFree.get(page), bytes);
            if (offset >= 0) {
                break;
            }
        }
        if (offset < 0) {
            int last = pages.size() - 1;
            if (last >= 0 && grow(last, bytes)) {
                page = last;
            } else if (addPage(bytes)) {
                page = pages.size() - 1;
            } else {
                overflowed++;
                return;
            }
            offset = allocate(pageFree.get(page), bytes);
        }
        MemorySegment encoder = MemorySegment.NULL;
        MemorySegment commandBuffer = MemorySegment.NULL;
        try (Arena submitArena = Arena.ofConfined()) {
            encoder = Wgpu.require(WebGPU.wgpuDeviceCreateCommandEncoder(device, MemorySegment.NULL), "terrain copy encoder");
            WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder, srcBuffer, srcOffset, pages.get(page), offset, bytes);
            commandBuffer = Wgpu.require(WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL), "terrain copy command buffer");
            MemorySegment commands = submitArena.allocate(ValueLayout.ADDRESS, 1);
            commands.setAtIndex(ValueLayout.ADDRESS, 0, commandBuffer);
            WebGPU.wgpuQueueSubmit(queue, 1, commands);
        } finally {
            if (!commandBuffer.equals(MemorySegment.NULL)) {
                WebGPU.wgpuCommandBufferRelease(commandBuffer);
            }
            if (!encoder.equals(MemorySegment.NULL)) {
                WebGPU.wgpuCommandEncoderRelease(encoder);
            }
        }
        chunks.put(glBuffer, pack(page, offset, vertexCount));
        stamp++;
    }

    private static long allocate(TreeMap<Long, Long> free, long bytes) {
        for (Map.Entry<Long, Long> range : free.entrySet()) {
            // Read both before removing: TreeMap.remove can recycle this entry
            // node for its successor, so the entry is stale afterwards.
            long offset = range.getKey();
            long size = range.getValue();
            if (size >= bytes) {
                free.remove(offset);
                if (size > bytes) {
                    free.put(offset + bytes, size - bytes);
                }
                return offset;
            }
        }
        return -1;
    }

    private static void freeRange(TreeMap<Long, Long> free, long offset, long bytes) {
        Map.Entry<Long, Long> before = free.floorEntry(offset);
        if (before != null && before.getKey() + before.getValue() == offset) {
            long start = before.getKey();
            bytes += before.getValue();
            free.remove(start);
            offset = start;
        }
        Long after = free.remove(offset + bytes);
        if (after != null) {
            bytes += after;
        }
        free.put(offset, bytes);
    }

    /** Starts the frame's draw list under the camera's projection·modelview (GL column-major). */
    public void beginFrame(float[] mvp, float[] mv, float[] fog) {
        drawCount = 0;
        frameQuads = 0;
        frameTotalQuads = 0;
        cullFacing = false;
        MemorySegment.copy(mvp, 0, cameraStaging, ValueLayout.JAVA_FLOAT, 0, 16);
        MemorySegment.copy(mv, 0, cameraStaging, ValueLayout.JAVA_FLOAT, 64, 16);
        // fog: mode,start,end,density,r,g,b,radial (FogCapture layout)
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 128, fog[1]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 132, fog[2]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 136, fog[3]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 140, fog[0]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 144, fog[4]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 148, fog[5]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 152, fog[6]);
        cameraStaging.set(ValueLayout.JAVA_FLOAT, 156, fog[7]);
    }

    /** Moves whenever an arena entry is added, replaced or removed, and when
     * a pipeline is created: what render chunks cached under an older stamp
     * is read again. While chunks are being rebuilt (some tens of times a
     * second) those frames take the slow path; all the others do not. */
    private static long stamp = 1;

    public static long stamp() {
        return stamp;
    }

    private long lookups;

    /** Hash lookups since the last call (the log line's {@code lookups=}). */
    public long takeLookups() {
        long n = lookups;
        lookups = 0;
        return n;
    }

    /** The arena entry of a chunk layer's buffer, or -1 when it has none. */
    public long entry(int glBuffer) {
        lookups++;
        return chunks.get(glBuffer);
    }

    /** Queues one visible chunk layer at its camera-relative offset. */
    public void add(int glBuffer, float dx, float dy, float dz, int layer) {
        add(chunks.get(glBuffer), dx, dy, dz, layer);
    }

    /** The frame's draw records, eight ints each, in emission order; plain
     * arrays, copied to the upload staging once per frame. */
    private final int[] drawInts = new int[MAX_DRAWS * 8];
    private final int[] sortedInts = new int[MAX_DRAWS * 8];
    private final int[] indirectInts = new int[MAX_DRAWS * 5];

    private boolean cullFacing;
    private float eyeX;
    private float eyeY;
    private float eyeZ;
    private long frameTotalQuads;
    private long lastTotalQuads;

    /** Quads in the visible section layers before facing culling. */
    public long lastTotalQuads() {
        return lastTotalQuads;
    }

    /** The frame's camera: where the eye is relative to the view origin the
     * draw offsets are measured from (third person moves it; the modelview
     * says where). Facing culling is on only for a perspective projection
     * and a modelview that is a pure rotation and translation; anything else
     * draws every quad, as before. */
    public void camera(float[] pj, float[] mv) {
        cullFacing = false;
        if (!FACING || pj[15] != 0f || pj[11] == 0f) {
            return;
        }
        for (int c = 0; c < 3; c++) {
            float len = mv[c * 4] * mv[c * 4] + mv[c * 4 + 1] * mv[c * 4 + 1] + mv[c * 4 + 2] * mv[c * 4 + 2];
            if (Math.abs(len - 1f) > 1e-3f) {
                return;
            }
        }
        if (mv[3] != 0f || mv[7] != 0f || mv[11] != 0f || mv[15] != 1f) {
            return;
        }
        // eye = -R^T t
        eyeX = -(mv[0] * mv[12] + mv[1] * mv[13] + mv[2] * mv[14]);
        eyeY = -(mv[4] * mv[12] + mv[5] * mv[13] + mv[6] * mv[14]);
        eyeZ = -(mv[8] * mv[12] + mv[9] * mv[13] + mv[10] * mv[14]);
        cullFacing = true;
    }

    public void add(long entry, float dx, float dy, float dz, int layer) {
        add(entry, null, dx, dy, dz, layer);
    }

    /** {@code groups}: the layer's facing groups (opaque layers stored
     * sorted) or null. With groups, only the runs of quads that can face the
     * camera are drawn; neighbouring runs merge into one draw. */
    public void add(long entry, int[] groups, float dx, float dy, float dz, int layer) {
        if (entry < 0) {
            return;
        }
        int quads = vertices(entry) / 4;
        frameTotalQuads += quads;
        if (groups == null || !cullFacing || layer == 3) {
            emit(entry, 0, quads, dx, dy, dz, layer);
            return;
        }
        // The eye in this section's own coordinates (its box is 0..16).
        float cx = eyeX - dx;
        float cy = eyeY - dy;
        float cz = eyeZ - dz;
        final float slack = 0.01f;
        int first = 0;
        int run = 0;
        int cursor = 0;
        for (int g = 0; g < GROUPS; g++) {
            int n = groups[g];
            boolean visible = switch (g) {
                case 0 -> cx < 16f + slack;
                case 1 -> cx > -slack;
                case 2 -> cy < 16f + slack;
                case 3 -> cy > -slack;
                case 4 -> cz < 16f + slack;
                case 5 -> cz > -slack;
                default -> true;
            };
            if (n > 0) {
                if (visible) {
                    if (run == 0) {
                        first = cursor;
                    }
                    run += n;
                } else if (run > 0) {
                    emit(entry, first, run, dx, dy, dz, layer);
                    run = 0;
                }
            }
            cursor += n;
        }
        if (run > 0) {
            emit(entry, first, run, dx, dy, dz, layer);
        }
    }

    private void emit(long entry, int firstQuad, int quads, float dx, float dy, float dz, int layer) {
        if (drawCount >= MAX_DRAWS || quads <= 0) {
            return;
        }
        int at = drawCount * 8;
        drawInts[at] = Float.floatToRawIntBits(dx);
        drawInts[at + 1] = Float.floatToRawIntBits(dy);
        drawInts[at + 2] = Float.floatToRawIntBits(dz);
        // Word index of the run's first vertex: 7 words per vertex.
        drawInts[at + 3] = (int) (offset(entry) / 4) + firstQuad * 28;
        drawInts[at + 4] = layer;
        // Sort key: solid, then the cutout layers, then translucent; then page.
        drawPage[drawCount] = (layer == 0 ? 0 : layer == 3 ? 2 * MAX_PAGES : MAX_PAGES) + page(entry);
        maxQuads = Math.max(maxQuads, quads);
        frameQuads += quads;
        drawVerts[drawCount++] = quads * 6;
    }

    public int drawCount() {
        return drawCount;
    }

    private int maxQuads;
    private int frameQuads;
    private int lastSections;
    private long lastQuads;
    private MemorySegment indexBuffer = MemorySegment.NULL;
    private int indexQuads;

    /** Section layers and quads submitted in the last drawn frame. */
    public int lastSections() {
        return lastSections;
    }

    public long lastQuads() {
        return lastQuads;
    }

    /** The shared index pattern (0 1 2, 0 2 3 per quad), long enough for the
     * largest section mesh drawn. Grows by doubling; never shrinks. */
    private void ensureIndices(int quads) {
        if (quads <= indexQuads) {
            return;
        }
        int capacity = Math.max(16384, Integer.highestOneBit(Math.max(1, quads - 1)) << 1);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment data = scratch.allocate((long) capacity * 24, 4);
            for (int q = 0; q < capacity; q++) {
                long at = (long) q * 24;
                int v = q * 4;
                data.set(ValueLayout.JAVA_INT, at, v);
                data.set(ValueLayout.JAVA_INT, at + 4, v + 1);
                data.set(ValueLayout.JAVA_INT, at + 8, v + 2);
                data.set(ValueLayout.JAVA_INT, at + 12, v);
                data.set(ValueLayout.JAVA_INT, at + 16, v + 2);
                data.set(ValueLayout.JAVA_INT, at + 20, v + 3);
            }
            MemorySegment bigger = buffer((long) capacity * 24, Wgpu.BUFFER_USAGE_INDEX, "terrain quad indices");
            WebGPU.wgpuQueueWriteBuffer(queue, bigger, 0, data, (long) capacity * 24);
            if (!indexBuffer.equals(MemorySegment.NULL)) {
                WebGPU.wgpuBufferRelease(indexBuffer);
            }
            indexBuffer = bigger;
            indexQuads = capacity;
        }
    }

    public int pages() {
        return pages.size();
    }

    public int residentChunks() {
        return chunks.size();
    }

    public long overflowed() {
        return overflowed;
    }

    /** A texture was invalidated: its view may be destroyed and a replacement
     * can reuse the same handle address, so the atlas/lightmap bind group must
     * be rebuilt rather than matched by view pointer. */
    public void forgetTextures() {
        if (!group1.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(group1);
        }
        group1 = MemorySegment.NULL;
        group1Atlas = MemorySegment.NULL;
        group1Light = MemorySegment.NULL;
    }

    /** Records the frame's terrain into {@code pass}. */
    public void draw(MemorySegment pass, MemorySegment atlasView, MemorySegment lightView) {
        draw(pass, atlasView, lightView, null);
    }

    /** As {@link #draw(MemorySegment, MemorySegment, MemorySegment)}, with
     * {@code betweenLayers} recorded after the opaque layers and before the
     * translucent one: where vanilla draws entities and everything else that
     * must show through water. It may bind anything; the terrain state is
     * re-established after it. Returns false when it was not run (nothing to
     * draw): the caller records that content itself then. */
    public boolean draw(MemorySegment pass, MemorySegment atlasView, MemorySegment lightView,
            Runnable betweenLayers) {
        if (drawCount == 0 || atlasView.equals(MemorySegment.NULL) || lightView.equals(MemorySegment.NULL)) {
            return false;
        }
        if (!atlasView.equals(group1Atlas) || !lightView.equals(group1Light)) {
            if (!group1.equals(MemorySegment.NULL)) {
                WebGPU.wgpuBindGroupRelease(group1);
            }
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = arena.allocate(bindStride * 4).fill((byte) 0);
            MemorySegment[] resources = { atlasView, atlasSampler, lightView, lightSampler };
            for (int i = 0; i < 4; i++) {
                MemorySegment entry = bindings.asSlice(bindStride * i, WGPUBindGroupEntry.layout());
                WGPUBindGroupEntry.binding(entry, i);
                if ((i & 1) == 0) {
                    WGPUBindGroupEntry.textureView(entry, resources[i]);
                } else {
                    WGPUBindGroupEntry.sampler(entry, resources[i]);
                }
            }
            MemorySegment descriptor = arena.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout1);
            WGPUBindGroupDescriptor.entryCount(descriptor, 4);
            WGPUBindGroupDescriptor.entries(descriptor, bindings);
            group1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "terrain group1");
            group1Atlas = atlasView;
            group1Light = lightView;
        }
        // Group the frame's draws by page (counting sort; with one page this is a
        // straight copy) so each page is one bind group and one multi-draw.
        int pageCount = pages.size();
        int keys = MAX_PAGES * 3;
        int[] starts = new int[keys + 1];
        for (int i = 0; i < drawCount; i++) {
            starts[drawPage[i] + 1]++;
        }
        for (int k = 0; k < keys; k++) {
            starts[k + 1] += starts[k];
        }
        int[] cursor = java.util.Arrays.copyOf(starts, keys);
        for (int i = 0; i < drawCount; i++) {
            int slot = cursor[drawPage[i]]++;
            System.arraycopy(drawInts, i * 8, sortedInts, slot * 8, 5);
            sortedPage[slot] = drawVerts[i];
            int at = slot * 5;
            indirectInts[at] = drawVerts[i];
            indirectInts[at + 1] = 1;
            indirectInts[at + 2] = 0;
            indirectInts[at + 3] = 0;
            indirectInts[at + 4] = slot;
        }
        MemorySegment.copy(sortedInts, 0, sortedStaging, ValueLayout.JAVA_INT, 0, drawCount * 8);
        MemorySegment.copy(indirectInts, 0, indirectStaging, ValueLayout.JAVA_INT, 0, drawCount * 5);
        ensureIndices(maxQuads);
        lastSections = drawCount;
        lastQuads = frameQuads;
        lastTotalQuads = frameTotalQuads;
        WebGPU.wgpuQueueWriteBuffer(queue, cameraBuffer, 0, cameraStaging, CAMERA_BYTES);
        WebGPU.wgpuQueueWriteBuffer(queue, drawBuffer, 0, sortedStaging, (long) drawCount * DRAW_BYTES);
        if (indirect) {
            WebGPU.wgpuQueueWriteBuffer(queue, indirectBuffer, 0, indirectStaging, (long) drawCount * INDIRECT_BYTES);
        }
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, group1, 0, MemorySegment.NULL);
        MemorySegment boundPipeline = MemorySegment.NULL;
        for (int k = 0; k < keys; k++) {
            if (k == 2 * MAX_PAGES && betweenLayers != null) {
                betweenLayers.run();
                WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, group1, 0, MemorySegment.NULL);
                boundPipeline = MemorySegment.NULL;
            }
            int first = starts[k];
            int count = starts[k + 1] - first;
            if (count == 0) {
                continue;
            }
            MemorySegment wanted = k < MAX_PAGES ? (solidShader ? solidPipeline : pipeline)
                    : k < 2 * MAX_PAGES ? pipeline : translucentPipeline;
            if (!wanted.equals(boundPipeline)) {
                WebGPU.wgpuRenderPassEncoderSetPipeline(pass, wanted);
                WebGPU.wgpuRenderPassEncoderSetIndexBuffer(pass, indexBuffer, WebGPU.WGPUIndexFormat_Uint32(), 0,
                        (long) indexQuads * 24);
                boundPipeline = wanted;
            }
            WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, pageGroups.get(k % MAX_PAGES), 0, MemorySegment.NULL);
            if (indirect) {
                WebGPU.wgpuRenderPassEncoderMultiDrawIndexedIndirect(pass, indirectBuffer,
                        (long) first * INDIRECT_BYTES, count);
            } else {
                for (int i = first; i < first + count; i++) {
                    WebGPU.wgpuRenderPassEncoderDrawIndexed(pass, sortedPage[i], 1, 0, 0, i);
                }
            }
        }
        return betweenLayers != null;
    }

    public long arenaBytes() {
        long total = 0;
        for (long size : pageSize) {
            total += size;
        }
        return total;
    }

    public long freeBytes() {
        long total = 0;
        for (TreeMap<Long, Long> free : pageFree) {
            for (long size : free.values()) {
                total += size;
            }
        }
        return total;
    }

    public long grows() {
        return grows;
    }

    public boolean indirect() {
        return indirect;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (!group1.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(group1);
        }
        for (MemorySegment group : pageGroups) {
            WebGPU.wgpuBindGroupRelease(group);
        }
        WebGPU.wgpuRenderPipelineRelease(pipeline);
        WebGPU.wgpuRenderPipelineRelease(translucentPipeline);
        WebGPU.wgpuRenderPipelineRelease(solidPipeline);
        WebGPU.wgpuSamplerRelease(atlasSampler);
        WebGPU.wgpuSamplerRelease(lightSampler);
        pages.add(drawBuffer);
        pages.add(cameraBuffer);
        if (indirect) {
            pages.add(indirectBuffer);
        }
        for (MemorySegment buffer : pages) {
            WebGPU.wgpuBufferDestroy(buffer);
            WebGPU.wgpuBufferRelease(buffer);
        }
    }
}
