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
 * World-space entity models: static per-model quad geometry (pos3 uv2 normal3,
 * stride 8 floats — the layout {@code EntityModels} extracts from vanilla's
 * ModelRenderer boxes) in one persistent storage buffer, one draw per posed
 * node per frame. The draw record carries the composed modelview (camera
 * rotation · entity translation · renderer ops · node chain, all composed
 * CPU-side), colour, hurt/team overlay, lightmap uv and alpha test — the same
 * inputs the Rust entity shader consumed, with the same fixed-function math:
 * two directional lights (0.6 diffuse each) plus 0.4 ambient, the
 * inverse-transpose normal matrix, per-vertex clamp before the texture
 * modulates, overlay mix before the lightmap multiply, GL alpha test and
 * fixed-function fog.
 *
 * <p>Ring slot layout: the camera block (proj, fog, eye-space light
 * directions) at offset 0 padded to 256 bytes, then the frame's draw records.
 * Both group-0 buffer bindings use dynamic offsets into the slot, the mesh
 * pipeline's pattern.
 */
public final class EntityPipeline implements AutoCloseable {
    /** Model vertex store: append-only, sized for hundreds of vanilla-scale
     * models (a pig is ~150 vertices). Registration is rare, so growth simply
     * rewrites the CPU mirror into a new buffer. */
    private static final int VERTEX_START = 1 << 18;
    private static final int MAX_VERTICES = 1 << 22;
    private static final int VERTEX_FLOATS = 8;
    private static final int START_DRAWS = 1024;
    private static final long MAX_SLOT_BYTES = 16L << 20;
    /** Per-draw record: 48 words (192 bytes), layout mirroring the WGSL struct. */
    private static final int DRAW_WORDS = 48;
    /** Camera block size and its padding inside the ring slot (uniform and
     * storage offset alignment are both 256 on every desktop adapter). */
    private static final int CAMERA_BYTES = 176;
    private static final int CAMERA_SLOT = 256;

    private static final String WGSL = """
        struct Camera {
            proj: mat4x4<f32>,
            // x start, y end, z density, w mode (0 off, 1 linear, 2 exp, 3 exp2)
            fog: vec4<f32>,
            // rgb colour, a = 1 for radial distance, 0 for eye-plane depth
            fog_color: vec4<f32>,
            // Eye-space directions of vanilla's two entity lights (xyz).
            light0: vec4<f32>,
            light1: vec4<f32>,
        };
        @group(0) @binding(0) var<uniform> cam: Camera;
        struct Draw {
            mv0: vec4<f32>,
            mv1: vec4<f32>,
            mv2: vec4<f32>,
            mv3: vec4<f32>,
            color: vec4<f32>,
            overlay: vec4<f32>,
            luv: vec2<f32>,
            alphaRef: f32,
            alphaFunc: u32,
            flags: u32,
            basev: u32,
            pad0: u32,
            pad1: u32,
            tm0: vec4<f32>,
            tm1: vec4<f32>,
            tm2: vec4<f32>,
            tm3: vec4<f32>,
        };
        struct Draws { items: array<Draw> };
        @group(0) @binding(1) var<storage, read> draws: Draws;
        struct Vertices { items: array<f32> };
        @group(0) @binding(2) var<storage, read> verts: Vertices;
        @group(1) @binding(0) var tex: texture_2d<f32>;
        @group(1) @binding(1) var tex_sam: sampler;
        @group(1) @binding(2) var light: texture_2d<f32>;
        @group(1) @binding(3) var light_sam: sampler;

        struct VOut {
            @builtin(position) @invariant clip: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) color: vec4<f32>,
            @location(2) lit: vec3<f32>,
            @location(3) fog_dist: f32,
            @location(4) @interpolate(flat) instance: u32,
        };

        @vertex
        fn vs(@builtin(vertex_index) vi: u32, @builtin(instance_index) ii: u32) -> VOut {
            let corner_map = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let d = draws.items[ii];
            let source = d.basev + (vi / 6u) * 4u + corner_map[vi % 6u];
            let base = source * 8u;
            let pos = vec3<f32>(verts.items[base], verts.items[base + 1u], verts.items[base + 2u]);
            let normal = vec3<f32>(verts.items[base + 5u], verts.items[base + 6u], verts.items[base + 7u]);
            let mv = mat4x4<f32>(d.mv0, d.mv1, d.mv2, d.mv3);
            let eye4 = mv * vec4<f32>(pos, 1.0);
            var out: VOut;
            out.clip = cam.proj * eye4;
            // GL NDC z is [-w, w]; wgpu's is [0, w].
            out.clip.z = (out.clip.z + out.clip.w) * 0.5;
            let tm = mat4x4<f32>(d.tm0, d.tm1, d.tm2, d.tm3);
            out.uv = (tm * vec4<f32>(verts.items[base + 3u], verts.items[base + 4u], 0.0, 1.0)).xy;
            out.instance = ii;
            out.lit = textureSampleLevel(light, light_sam, (d.luv + vec2<f32>(8.0)) / 256.0, 0.0).rgb;
            // RenderHelper.enableStandardItemLighting — GL COLOR_MATERIAL: the
            // shade multiplies the primary colour and the result is clamped
            // per vertex BEFORE the texture modulates.
            var shade = 1.0;
            if (d.flags & 1u) != 0u {
                let m = mat3x3<f32>(mv[0].xyz, mv[1].xyz, mv[2].xyz);
                let c0 = cross(m[1], m[2]);
                let c1 = cross(m[2], m[0]);
                let c2 = cross(m[0], m[1]);
                let nm = mat3x3<f32>(c0 / dot(m[0], c0), c1 / dot(m[0], c0), c2 / dot(m[0], c0));
                let n = normalize(nm * normal);
                shade = 0.4 + 0.6 * max(dot(n, cam.light0.xyz), 0.0) + 0.6 * max(dot(n, cam.light1.xyz), 0.0);
            }
            out.color = vec4<f32>(clamp(d.color.rgb * shade, vec3<f32>(0.0), vec3<f32>(1.0)),
                    clamp(d.color.a, 0.0, 1.0));
            out.fog_dist = select(abs(eye4.z), length(eye4.xyz), cam.fog_color.a > 0.5);
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            let d = draws.items[input.instance];
            var c = input.color * textureSample(tex, tex_sam, input.uv);
            // GL alpha test: func is the GL enum (512 NEVER .. 519 ALWAYS).
            var keep = true;
            switch d.alphaFunc {
                case 512u: { keep = false; }
                case 513u: { keep = c.a < d.alphaRef; }
                case 514u: { keep = c.a == d.alphaRef; }
                case 515u: { keep = c.a <= d.alphaRef; }
                case 516u: { keep = c.a > d.alphaRef; }
                case 517u: { keep = c.a != d.alphaRef; }
                case 518u: { keep = c.a >= d.alphaRef; }
                default: {}
            }
            if !keep {
                discard;
            }
            let shaded = mix(c.rgb, d.overlay.rgb, d.overlay.a);
            var rgb = shaded * input.lit;
            let mode = u32(cam.fog.w);
            if (d.flags & 2u) != 0u && mode != 0u {
                var f = 1.0;
                if (mode == 1u) {
                    f = (cam.fog.y - input.fog_dist) / max(cam.fog.y - cam.fog.x, 0.0001);
                } else if (mode == 2u) {
                    f = exp(-cam.fog.z * input.fog_dist);
                } else {
                    let k = cam.fog.z * input.fog_dist;
                    f = exp(-k * k);
                }
                // Flag 4: this draw's fog colour is black (additive layers).
                let fog_rgb = select(cam.fog_color.rgb, vec3<f32>(0.0), (d.flags & 4u) != 0u);
                rgb = mix(fog_rgb, rgb, clamp(f, 0.0, 1.0));
            }
            return vec4<f32>(rgb, c.a);
        }
        """;

    private final MemorySegment device;
    private final MemorySegment queue;
    private final Arena arena;
    private final MemorySegment layout0;
    private final MemorySegment layout1;
    private final MemorySegment pipelineLayout;
    private final MemorySegment shaderModule;
    private final int colorFormat;
    private final Map<Long, MemorySegment> variants = new HashMap<>();
    private final MemorySegment sampler;
    private final MemorySegment lightSampler;
    private final GpuRingBuffer ring;
    private final MemorySegment dynamicOffsets;
    private MemorySegment bindGroup0;
    private final Map<Integer, MemorySegment> bindGroups = new HashMap<>();

    // Persistent model vertex store: CPU mirror + GPU buffer, append-only.
    private MemorySegment vertexMirror;
    private MemorySegment vertexBuffer;
    private int vertexCount;
    private int vertexCapacity;
    private long vertexBufferBytes;

    // Per-draw CPU-side bookkeeping parallel to the ring records.
    private int[] drawTexture = new int[START_DRAWS];
    private int[] drawCull = new int[START_DRAWS];
    private int[] drawVerts = new int[START_DRAWS];
    private int[] drawSampler = new int[START_DRAWS];
    private long[] drawKey = new long[START_DRAWS];
    private int drawCount;
    private int overflowed;
    private int missing;
    private int drawn;

    public EntityPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        this.arena = arena;
        this.colorFormat = surfaceFormat;

        MemorySegment shader = createShader();
        shaderModule = shader;

        long entryStride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(entryStride * 3).fill((byte) 0);
        MemorySegment cameraEntry = entries.asSlice(0, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(cameraEntry, 0);
        WGPUBindGroupLayoutEntry.visibility(cameraEntry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment cameraBufferLayout = WGPUBindGroupLayoutEntry.buffer(cameraEntry);
        WGPUBufferBindingLayout.type(cameraBufferLayout, WebGPU.WGPUBufferBindingType_Uniform());
        WGPUBufferBindingLayout.hasDynamicOffset(cameraBufferLayout, 1);
        for (int i = 1; i <= 2; i++) {
            MemorySegment storageEntry = entries.asSlice(entryStride * i, WGPUBindGroupLayoutEntry.layout());
            WGPUBindGroupLayoutEntry.binding(storageEntry, i);
            WGPUBindGroupLayoutEntry.visibility(storageEntry, Wgpu.SHADER_STAGE_VERTEX | Wgpu.SHADER_STAGE_FRAGMENT);
            MemorySegment storageBuffer = WGPUBindGroupLayoutEntry.buffer(storageEntry);
            WGPUBufferBindingLayout.type(storageBuffer, WebGPU.WGPUBufferBindingType_ReadOnlyStorage());
            // Binding 1 (draws) rotates ring slots; binding 2 (model verts) is persistent.
            WGPUBufferBindingLayout.hasDynamicOffset(storageBuffer, i == 1 ? 1 : 0);
        }
        MemorySegment layout0Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout0Descriptor, 3);
        WGPUBindGroupLayoutDescriptor.entries(layout0Descriptor, entries);
        layout0 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout0Descriptor), "entity layout0");

        // Group 1: entity texture + sampler + lightmap + lightmap sampler.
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
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "entity layout1");

        MemorySegment layouts = arena.allocate(16);
        layouts.set(ValueLayout.ADDRESS, 0, layout0);
        layouts.set(ValueLayout.ADDRESS, 8, layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "entity pipeline layout");

        sampler = createSampler(WebGPU.WGPUFilterMode_Nearest());
        lightSampler = createSampler(WebGPU.WGPUFilterMode_Linear());

        // Pipelines are state variants now — created lazily by variant() as
        // draws with distinct GL state (cull, blend, depth func/write) arrive.

        // Six slots: the world batch and the hand batch each upload once per
        // frame, so a frame consumes two — keep three frames of buffering.
        ring = new GpuRingBuffer(device, queue, arena, CAMERA_SLOT + START_DRAWS * DRAW_WORDS * 4, 6,
                Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_UNIFORM, "entity draws");
        dynamicOffsets = arena.allocate(8, 4);

        vertexCapacity = VERTEX_START;
        vertexMirror = arena.allocate((long) vertexCapacity * VERTEX_FLOATS * 4, 8);
        vertexBuffer = createVertexBuffer((long) vertexCapacity * VERTEX_FLOATS * 4);
        vertexBufferBytes = (long) vertexCapacity * VERTEX_FLOATS * 4;

        bindGroup0 = createBindGroup0();
    }

    private MemorySegment createVertexBuffer(long bytes) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
            WGPUBufferDescriptor.size(descriptor, bytes);
            WGPUBufferDescriptor.usage(descriptor, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), "entity vertices");
        }
    }

    private MemorySegment createSampler(int filter) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
            WGPUSamplerDescriptor.addressModeU(descriptor, WebGPU.WGPUAddressMode_ClampToEdge());
            WGPUSamplerDescriptor.addressModeV(descriptor, WebGPU.WGPUAddressMode_ClampToEdge());
            WGPUSamplerDescriptor.addressModeW(descriptor, WebGPU.WGPUAddressMode_ClampToEdge());
            WGPUSamplerDescriptor.magFilter(descriptor, filter);
            WGPUSamplerDescriptor.minFilter(descriptor, filter);
            WGPUSamplerDescriptor.mipmapFilter(descriptor, filter == WebGPU.WGPUFilterMode_Linear()
                    ? WebGPU.WGPUMipmapFilterMode_Linear() : WebGPU.WGPUMipmapFilterMode_Nearest());
            WGPUSamplerDescriptor.lodMinClamp(descriptor, 0);
            WGPUSamplerDescriptor.lodMaxClamp(descriptor, 0);
            WGPUSamplerDescriptor.maxAnisotropy(descriptor, (short) 1);
            return Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, descriptor), "entity sampler");
        }
    }

    private MemorySegment createPipeline(MemorySegment vertex, MemorySegment primitive,
            MemorySegment multisample, MemorySegment fragment, MemorySegment depthStencil, String label) {
        MemorySegment descriptor = arena.allocate(WGPURenderPipelineDescriptor.layout()).fill((byte) 0);
        WGPURenderPipelineDescriptor.layout(descriptor, pipelineLayout);
        WGPURenderPipelineDescriptor.vertex(descriptor, vertex);
        WGPURenderPipelineDescriptor.primitive(descriptor, primitive);
        WGPURenderPipelineDescriptor.multisample(descriptor, multisample);
        WGPURenderPipelineDescriptor.fragment(descriptor, fragment);
        WGPURenderPipelineDescriptor.depthStencil(descriptor, depthStencil);
        return Wgpu.require(WebGPU.wgpuDeviceCreateRenderPipeline(device, descriptor), label);
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "entity shader");
    }

    // GL blend factor enum → small index for the variant key. gl 0/1,
    // 768-776, 32769-32772.
    private static int factorIndex(int gl) {
        if (gl == 0) {
            return 0;
        }
        if (gl == 1) {
            return 1;
        }
        if (gl >= 768 && gl <= 776) {
            return gl - 768 + 2;
        }
        return gl - 32769 + 11;
    }

    private static int factorWgpu(int index) {
        return switch (index) {
            case 0 -> WebGPU.WGPUBlendFactor_Zero();
            case 1 -> WebGPU.WGPUBlendFactor_One();
            case 2 -> WebGPU.WGPUBlendFactor_Src();
            case 3 -> WebGPU.WGPUBlendFactor_OneMinusSrc();
            case 4 -> WebGPU.WGPUBlendFactor_SrcAlpha();
            case 5 -> WebGPU.WGPUBlendFactor_OneMinusSrcAlpha();
            case 6 -> WebGPU.WGPUBlendFactor_DstAlpha();
            case 7 -> WebGPU.WGPUBlendFactor_OneMinusDstAlpha();
            case 8 -> WebGPU.WGPUBlendFactor_Dst();
            case 9 -> WebGPU.WGPUBlendFactor_OneMinusDst();
            case 10 -> WebGPU.WGPUBlendFactor_SrcAlphaSaturated();
            case 11, 13 -> WebGPU.WGPUBlendFactor_Constant();
            default -> WebGPU.WGPUBlendFactor_OneMinusConstant();
        };
    }

    private static int compareWgpu(int gl) {
        return switch (gl) {
            case 512 -> WebGPU.WGPUCompareFunction_Never();
            case 513 -> WebGPU.WGPUCompareFunction_Less();
            case 514 -> WebGPU.WGPUCompareFunction_Equal();
            case 516 -> WebGPU.WGPUCompareFunction_Greater();
            case 517 -> WebGPU.WGPUCompareFunction_NotEqual();
            case 518 -> WebGPU.WGPUCompareFunction_GreaterEqual();
            case 519 -> WebGPU.WGPUCompareFunction_Always();
            default -> WebGPU.WGPUCompareFunction_LessEqual();
        };
    }

    /** GL state key: cull bit0, depth-write bit1, depth func bits2-4
     * (gl 512-519 minus 512), blend-on bit5, then the four blend factors at
     * 4 bits each (bits 6-21), equations bits 22-27 (gl 32774-32779 minus
     * 32774, rgb then alpha). */
    public static long variantKey(boolean cull, boolean depthWrite, int depthFunc,
            boolean blendOn, int[] blend) {
        long key = (cull ? 1 : 0) | (depthWrite ? 2 : 0) | ((long) (depthFunc - 512) << 2)
                | (blendOn ? 32 : 0);
        if (blendOn) {
            key |= ((long) factorIndex(blend[0])) << 6 | ((long) factorIndex(blend[1])) << 10
                    | ((long) factorIndex(blend[2])) << 14 | ((long) factorIndex(blend[3])) << 18
                    | ((long) (blend[4] - 32774)) << 22 | ((long) (blend[5] - 32774)) << 25;
        }
        return key;
    }

    /** The variant pipeline for one GL state key, created on first use. */
    public MemorySegment variant(long key) {
        MemorySegment known = variants.get(key);
        if (known != null) {
            return known;
        }
        long began = System.nanoTime();
        boolean cull = (key & 1) != 0;
        boolean depthWrite = (key & 2) != 0;
        int depthFunc = (int) ((key >>> 2) & 7) + 512;
        boolean blendOn = (key & 32) != 0;

        MemorySegment vertex = arena.allocate(WGPUVertexState.layout()).fill((byte) 0);
        WGPUVertexState.module(vertex, shaderModule);
        WGPUVertexState.entryPoint(vertex, Wgpu.stringView(arena, "vs"));
        WGPUVertexState.bufferCount(vertex, 0);

        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, colorFormat);
        WGPUColorTargetState.writeMask(target, 0xFL);
        MemorySegment blend = arena.allocate(WGPUBlendState.layout()).fill((byte) 0);
        MemorySegment blendColor = WGPUBlendState.color(blend);
        MemorySegment blendAlpha = WGPUBlendState.alpha(blend);
        if (blendOn) {
            int srcRgb = (int) ((key >>> 6) & 15);
            int dstRgb = (int) ((key >>> 10) & 15);
            int srcA = (int) ((key >>> 14) & 15);
            int dstA = (int) ((key >>> 18) & 15);
            WGPUBlendComponent.operation(blendColor, operationWgpu((int) ((key >>> 22) & 7)));
            WGPUBlendComponent.srcFactor(blendColor, factorWgpu(srcRgb));
            WGPUBlendComponent.dstFactor(blendColor, factorWgpu(dstRgb));
            WGPUBlendComponent.operation(blendAlpha, operationWgpu((int) ((key >>> 25) & 7)));
            WGPUBlendComponent.srcFactor(blendAlpha, factorWgpu(srcA));
            WGPUBlendComponent.dstFactor(blendAlpha, factorWgpu(dstA));
        } else {
            // Blending disabled: the target carries no blend state — but a
            // non-null blend pointer with One/Zero keeps the same result if
            // wgpu insists on the struct, so use the classic off state.
            WGPUBlendComponent.operation(blendColor, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(blendColor, WebGPU.WGPUBlendFactor_One());
            WGPUBlendComponent.dstFactor(blendColor, WebGPU.WGPUBlendFactor_Zero());
            WGPUBlendComponent.operation(blendAlpha, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(blendAlpha, WebGPU.WGPUBlendFactor_One());
            WGPUBlendComponent.dstFactor(blendAlpha, WebGPU.WGPUBlendFactor_Zero());
        }
        WGPUColorTargetState.blend(target, blendOn ? blend : MemorySegment.NULL);

        MemorySegment fragment = arena.allocate(WGPUFragmentState.layout()).fill((byte) 0);
        WGPUFragmentState.module(fragment, shaderModule);
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs"));
        WGPUFragmentState.targetCount(fragment, 1);
        WGPUFragmentState.targets(fragment, target);

        MemorySegment primitive = arena.allocate(WGPUPrimitiveState.layout()).fill((byte) 0);
        WGPUPrimitiveState.topology(primitive, WebGPU.WGPUPrimitiveTopology_TriangleList());
        WGPUPrimitiveState.frontFace(primitive, WebGPU.WGPUFrontFace_CCW());
        WGPUPrimitiveState.cullMode(primitive,
                cull ? WebGPU.WGPUCullMode_Back() : WebGPU.WGPUCullMode_None());

        MemorySegment multisample = arena.allocate(WGPUMultisampleState.layout()).fill((byte) 0);
        WGPUMultisampleState.count(multisample, 1);
        WGPUMultisampleState.mask(multisample, -1);

        MemorySegment depthStencil = arena.allocate(WGPUDepthStencilState.layout()).fill((byte) 0);
        WGPUDepthStencilState.format(depthStencil, WebGPU.WGPUTextureFormat_Depth32Float());
        WGPUDepthStencilState.depthWriteEnabled(depthStencil, depthWrite ? 1 : 0);
        WGPUDepthStencilState.depthCompare(depthStencil, compareWgpu(depthFunc));
        Wgpu.stencilDefaults(WGPUDepthStencilState.stencilFront(depthStencil));
        Wgpu.stencilDefaults(WGPUDepthStencilState.stencilBack(depthStencil));

        MemorySegment created = createPipeline(vertex, primitive, multisample, fragment, depthStencil,
                "entity variant " + key);
        variants.put(key, created);
        Warmup.pipelineCreated("entity", key, System.nanoTime() - began);
        return created;
    }

    /** Compiles the variants earlier sessions needed, at start-up. */
    public void warm() {
        for (long key : Warmup.pipelineKeys("entity")) {
            try {
                variant(key);
            } catch (RuntimeException stale) {
                // A key from another build: skipped, recompiled on demand.
            }
        }
    }

    private static int operationWgpu(int index) {
        return switch (index) {
            case 0 -> WebGPU.WGPUBlendOperation_Add();
            case 1 -> WebGPU.WGPUBlendOperation_Subtract();
            case 2 -> WebGPU.WGPUBlendOperation_ReverseSubtract();
            case 3 -> WebGPU.WGPUBlendOperation_Min();
            case 4 -> WebGPU.WGPUBlendOperation_Max();
            default -> WebGPU.WGPUBlendOperation_Add();
        };
    }

    private MemorySegment createBindGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = scratch.allocate(bindStride * 3).fill((byte) 0);
            MemorySegment cameraBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(cameraBinding, 0);
            WGPUBindGroupEntry.buffer(cameraBinding, ring.buffer());
            WGPUBindGroupEntry.offset(cameraBinding, 0);
            WGPUBindGroupEntry.size(cameraBinding, CAMERA_BYTES);
            MemorySegment drawsBinding = bindings.asSlice(bindStride, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(drawsBinding, 1);
            WGPUBindGroupEntry.buffer(drawsBinding, ring.buffer());
            WGPUBindGroupEntry.offset(drawsBinding, 0);
            WGPUBindGroupEntry.size(drawsBinding, ring.slotBytes() - CAMERA_SLOT);
            MemorySegment vertsBinding = bindings.asSlice(bindStride * 2, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(vertsBinding, 2);
            WGPUBindGroupEntry.buffer(vertsBinding, vertexBuffer);
            WGPUBindGroupEntry.offset(vertsBinding, 0);
            WGPUBindGroupEntry.size(vertsBinding, vertexBufferBytes);
            MemorySegment descriptor = scratch.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
            WGPUBindGroupDescriptor.layout(descriptor, layout0);
            WGPUBindGroupDescriptor.entryCount(descriptor, 3);
            WGPUBindGroupDescriptor.entries(descriptor, bindings);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "entity group0");
        }
    }

    /** One bind group per entity texture; the lightmap view is frame-stable,
     * and a re-uploaded texture invalidates through {@link #invalidate}. */
    /** Per-GL-state samplers, indexed by the low 6 sampler bits captured with
     * the texture (wrap/filter). Layout matches {@code EntityTextures#samplerFlags}.
     * The enchant glint needs repeat wrap for its 8x-scaled UVs — a fixed
     * clamp-to-edge sampler samples the glint texture's transparent edge and
     * the alpha test discards everything. */
    private final MemorySegment[] samplers = new MemorySegment[64];

    private MemorySegment samplerFor(int flags) {
        int key = flags & 0x3F;
        MemorySegment existing = samplers[key];
        if (existing != null) {
            return existing;
        }
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
            WGPUSamplerDescriptor.addressModeU(descriptor, addressMode((key >> 2) & 3));
            WGPUSamplerDescriptor.addressModeV(descriptor, addressMode((key >> 4) & 3));
            WGPUSamplerDescriptor.addressModeW(descriptor, WebGPU.WGPUAddressMode_ClampToEdge());
            WGPUSamplerDescriptor.magFilter(descriptor, (key & 2) != 0
                    ? WebGPU.WGPUFilterMode_Linear() : WebGPU.WGPUFilterMode_Nearest());
            WGPUSamplerDescriptor.minFilter(descriptor, (key & 1) != 0
                    ? WebGPU.WGPUFilterMode_Linear() : WebGPU.WGPUFilterMode_Nearest());
            WGPUSamplerDescriptor.mipmapFilter(descriptor, WebGPU.WGPUMipmapFilterMode_Nearest());
            WGPUSamplerDescriptor.lodMinClamp(descriptor, 0);
            WGPUSamplerDescriptor.lodMaxClamp(descriptor, 0);
            WGPUSamplerDescriptor.maxAnisotropy(descriptor, (short) 1);
            MemorySegment created = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, descriptor), "entity sampler");
            samplers[key] = created;
            return created;
        }
    }

    private static int addressMode(int wrap) {
        if (wrap == 1) {
            return WebGPU.WGPUAddressMode_ClampToEdge();
        }
        if (wrap == 2) {
            return WebGPU.WGPUAddressMode_MirrorRepeat();
        }
        return WebGPU.WGPUAddressMode_Repeat();
    }

    private MemorySegment bindGroupFor(int glId, int samplerFlags, MemorySegment view, MemorySegment lightView) {
        int key = (glId << 6) | (samplerFlags & 0x3F);
        MemorySegment existing = bindGroups.get(key);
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
            WGPUBindGroupEntry.sampler(samplerBinding, samplerFor(samplerFlags));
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
            MemorySegment created = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "entity group1");
            bindGroups.put(key, created);
            return created;
        }
    }

    /** A texture this pipeline bound was re-uploaded or deleted: its group is
     * stale. Keys are {@code (glId << 6) | samplerFlags} — drop every variant. */
    public void invalidate(int glId) {
        int base = glId << 6;
        for (int flags = 0; flags < 64; flags++) {
            MemorySegment group = bindGroups.remove(base | flags);
            if (group != null) {
                WebGPU.wgpuBindGroupRelease(group);
            }
        }
    }

    /** Lightmap view identity can change across frames (texture recreated):
     * dropping all groups rebinds the fresh view. */
    public void invalidateAll() {
        for (MemorySegment group : bindGroups.values()) {
            WebGPU.wgpuBindGroupRelease(group);
        }
        bindGroups.clear();
    }

    /** Appends one model node's quads (stride-8 floats: pos3 uv2 normal3) to
     * the persistent store and returns the base vertex index, or -1 when the
     * store is full. */
    public synchronized int addVertices(float[] quads) {
        int count = quads.length / VERTEX_FLOATS;
        if (count == 0) {
            return -1;
        }
        if (vertexCount + count > vertexCapacity) {
            int grown = vertexCapacity;
            while (vertexCount + count > grown && grown < MAX_VERTICES) {
                grown *= 2;
            }
            if (vertexCount + count > grown) {
                overflowed++;
                return -1;
            }
            vertexCapacity = grown;
            MemorySegment next = arena.allocate((long) vertexCapacity * VERTEX_FLOATS * 4, 8);
            MemorySegment.copy(vertexMirror, 0, next, 0, (long) vertexCount * VERTEX_FLOATS * 4);
            vertexMirror = next;
            MemorySegment old = vertexBuffer;
            vertexBuffer = createVertexBuffer((long) vertexCapacity * VERTEX_FLOATS * 4);
            vertexBufferBytes = (long) vertexCapacity * VERTEX_FLOATS * 4;
            WebGPU.wgpuBufferRelease(old);
            // Frames in flight read only; the new buffer gets the full mirror.
            MemorySegment full = vertexMirror.asSlice(0, (long) vertexCount * VERTEX_FLOATS * 4);
            if (vertexCount > 0) {
                WebGPU.wgpuQueueWriteBuffer(queue, vertexBuffer, 0, full, full.byteSize());
            }
            WebGPU.wgpuBindGroupRelease(bindGroup0);
            bindGroup0 = createBindGroup0();
        }
        int base = vertexCount;
        for (int i = 0; i < count * VERTEX_FLOATS; i++) {
            vertexMirror.set(ValueLayout.JAVA_FLOAT, ((long) base * VERTEX_FLOATS + i) * 4, quads[i]);
        }
        vertexCount += count;
        // Registration is rare (once per model): write the new slice only.
        MemorySegment slice = vertexMirror.asSlice((long) base * VERTEX_FLOATS * 4, (long) count * VERTEX_FLOATS * 4);
        WebGPU.wgpuQueueWriteBuffer(queue, vertexBuffer, (long) base * VERTEX_FLOATS * 4, slice, slice.byteSize());
        return base;
    }

    public int overflowed() {
        return overflowed;
    }

    public int missing() {
        return missing;
    }

    public int drawn() {
        return drawn;
    }

    /** Starts a frame: writes the camera block into the ring staging.
     * {@code proj} column-major 16, {@code light0}/{@code light1} eye-space
     * xyz light directions (camera rotation applied), {@code fog} the terrain
     * fog in FogCapture.snapshot order (mode, start, end, density, r, g, b, radial). Returns false
     * when the ring can't fit the frame. */
    public boolean beginFrame(float[] proj, float[] light0, float[] light1, float[] fog) {
        drawCount = 0;
        MemorySegment staging = ring.staging();
        for (int i = 0; i < 16; i++) {
            staging.set(ValueLayout.JAVA_FLOAT, i * 4L, proj[i]);
        }
        for (int i = 0; i < 4; i++) {
            // FogCapture.snapshot is (mode, start, end, density); the shader
            // block is (start, end, density, mode), as in TerrainPipeline.
            // Copied straight, the shader read start = mode and end = the
            // real start: everything fogged out far too close (in the End,
            // within ten blocks).
            staging.set(ValueLayout.JAVA_FLOAT, 64 + i * 4L, fog[(i + 1) & 3]);
            staging.set(ValueLayout.JAVA_FLOAT, 80 + i * 4L, fog[4 + i]);
            staging.set(ValueLayout.JAVA_FLOAT, 96 + i * 4L, i < 3 ? light0[i] : 0);
            staging.set(ValueLayout.JAVA_FLOAT, 112 + i * 4L, i < 3 ? light1[i] : 0);
        }
        return true;
    }

    /** Queues one node draw. {@code mv} is the fully composed column-major
     * modelview; the record layout matches the WGSL Draw struct. */
    public boolean draw(float[] mv, float[] color, float[] overlay, float lightU, float lightV,
            int alphaFunc, float alphaRef, int flags, int glTexture, int baseVertex, int quadCount, int cull,
            float[] texMatrix, long variantKey, int samplerFlags) {
        if (quadCount <= 0 || baseVertex < 0) {
            return true;
        }
        long needed = CAMERA_SLOT + (long) (drawCount + 1) * DRAW_WORDS * 4;
        if (needed > ring.slotBytes()) {
            if (!ring.ensure(needed * 2, MAX_SLOT_BYTES)) {
                overflowed++;
                return false;
            }
            WebGPU.wgpuBindGroupRelease(bindGroup0);
            bindGroup0 = createBindGroup0();
        }
        if (drawCount >= drawVerts.length) {
            int grown = drawVerts.length * 2;
            drawVerts = java.util.Arrays.copyOf(drawVerts, grown);
            drawTexture = java.util.Arrays.copyOf(drawTexture, grown);
            drawCull = java.util.Arrays.copyOf(drawCull, grown);
            drawKey = java.util.Arrays.copyOf(drawKey, grown);
            drawSampler = java.util.Arrays.copyOf(drawSampler, grown);
        }
        MemorySegment staging = ring.staging();
        long base = CAMERA_SLOT + (long) drawCount * DRAW_WORDS * 4;
        for (int i = 0; i < 16; i++) {
            staging.set(ValueLayout.JAVA_FLOAT, base + i * 4L, mv[i]);
        }
        for (int i = 0; i < 4; i++) {
            staging.set(ValueLayout.JAVA_FLOAT, base + 64 + i * 4L, color[i]);
            staging.set(ValueLayout.JAVA_FLOAT, base + 80 + i * 4L, overlay[i]);
        }
        staging.set(ValueLayout.JAVA_FLOAT, base + 96, lightU);
        staging.set(ValueLayout.JAVA_FLOAT, base + 100, lightV);
        staging.set(ValueLayout.JAVA_FLOAT, base + 104, alphaRef);
        staging.set(ValueLayout.JAVA_INT, base + 108, alphaFunc);
        staging.set(ValueLayout.JAVA_INT, base + 112, flags);
        staging.set(ValueLayout.JAVA_INT, base + 116, baseVertex);
        staging.set(ValueLayout.JAVA_INT, base + 120, 0);
        staging.set(ValueLayout.JAVA_INT, base + 124, 0);
        for (int i = 0; i < 16; i++) {
            staging.set(ValueLayout.JAVA_FLOAT, base + 128 + i * 4L, texMatrix[i]);
        }
        drawTexture[drawCount] = glTexture;
        drawCull[drawCount] = cull;
        drawKey[drawCount] = variantKey;
        drawSampler[drawCount] = samplerFlags;
        drawVerts[drawCount] = quadCount * 6;
        drawCount++;
        return true;
    }

    /** Draws the frame's queued nodes in emission order and resets the count. */
    public void draw(MemorySegment pass, MemorySegment lightView) {
        if (drawCount == 0) {
            return;
        }
        long slot = ring.uploadNext(CAMERA_SLOT + (long) drawCount * DRAW_WORDS * 4);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) slot);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) (slot + CAMERA_SLOT));
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup0, 2, dynamicOffsets);
        int currentTexture = -1;
        long currentKey = -1;
        boolean lightOk = lightView != null && !lightView.equals(MemorySegment.NULL);
        for (int i = 0; i < drawCount; i++) {
            int texture = drawTexture[i];
            MemorySegment view = JavaTextures.viewFor(texture);
            if (view == null || view.equals(MemorySegment.NULL) || !lightOk) {
                // Uncaptured (never GL-uploaded) texture: skip the draw, a
                // NULL view is a fatal bind group error in wgpu-native.
                missing++;
                continue;
            }
            drawn++;
            int composite = (texture << 6) | (drawSampler[i] & 0x3F);
            if (composite != currentTexture) {
                WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1,
                        bindGroupFor(texture, drawSampler[i], view, lightView), 0, MemorySegment.NULL);
                currentTexture = composite;
            }
            long key = drawKey[i];
            if (key != currentKey) {
                WebGPU.wgpuRenderPassEncoderSetPipeline(pass, variant(key));
                currentKey = key;
            }
            // The draw index addresses the draws array from the slot base, so
            // the shader's instance index must be the record ordinal.
            WebGPU.wgpuRenderPassEncoderDraw(pass, drawVerts[i], 1, 0, i);
        }
        drawCount = 0;
    }

    @Override
    public void close() {
        // The owning probe closes the device; buffers and groups die with it.
    }
}
