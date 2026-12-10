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
 * Residual tessellator meshes: arbitrary GUI-scope geometry the semantic
 * funnels (text, rects, item quads) didn't claim. Java normalizes every
 * source vertex format into a canonical layout at emission Ã¢â‚¬â€ pos3 uv2
 * color1 packed, 6 floats per vertex Ã¢â‚¬â€ so the shader is format-independent.
 * One instance per tessellator draw carries the screen-space transform rows,
 * the modulating color (white when the source format has vertex colors, the
 * fixed-function color otherwise Ã¢â‚¬â€ GL's vertex-color-wins rule) and the
 * source draw mode. Quads expand to triangles in the shader with the same
 * corner map the item pipeline uses; triangles index directly. Painter
 * order, no depth writes: GUI meshes layer by emission sequence.
 */
public final class MeshPipeline implements AutoCloseable {
    /** Vanilla GUI meshes (the inventory player model) fit the start sizes;
     * mod GUIs grow both batches on demand, bounded by the binding limit. */
    private static final int START_MESHES = 256;
    private static final int START_VERTICES = 16384;
    private static final long MAX_SLOT_BYTES = 128L << 20;
    private static final int MESH_INSTANCE_BYTES = 96;
    /** 9 floats per canonical vertex: pos3 uv2 colorBits1 lightmapUv2 q. */
    private static final int VERTEX_FLOATS = 9;

    private static final String WGSL = """
        // fog: mode (0 off, 1 linear, 2 exp, 3 exp2), start, end, density.
        struct Viewport { size: vec2<f32>, pad: vec2<f32>, fog: vec4<f32>, fog_color: vec4<f32> };
        @group(0) @binding(0) var<uniform> viewport: Viewport;
        struct Mesh {
            m0: vec4<f32>,
            m1: vec4<f32>,
            m2: vec4<f32>,
            m3: vec4<f32>,
            color: u32,
            basev: u32,
            vcount: u32,
            mode: u32,
            alphaRef: f32,
            alphaFunc: u32,
            pad0: u32,
            pad1: u32,
        };
        struct Meshes { items: array<Mesh> };
        @group(0) @binding(1) var<storage, read> meshes: Meshes;
        struct Vertices { items: array<f32> };
        @group(0) @binding(2) var<storage, read> verts: Vertices;
        @group(1) @binding(0) var tex: texture_2d<f32>;
        @group(1) @binding(1) var tex_sam: sampler;
        @group(1) @binding(2) var tex1: texture_2d<f32>;

        struct VOut {
            @builtin(position) @invariant clip: vec4<f32>,
            @location(0) uvq: vec3<f32>,
            @location(1) color: vec4<f32>,
            @location(2) alphaRef: f32,
            @location(3) @interpolate(flat) alphaFunc: u32,
            @location(4) uv1: vec2<f32>,
            // rgb: fog colour; a: how much of the fragment survives (1 = no fog).
            @location(5) fog: vec4<f32>,
        };

        @vertex
        fn vs(@builtin(vertex_index) vertex_index: u32, @builtin(instance_index) instance: u32) -> VOut {
            let corner_map = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let q = meshes.items[instance];
            // GL_QUADS (7) expands four source vertices to six output indices;
            // GL_TRIANGLES (4) indexes the source stream directly.
            var source: u32;
            if (q.mode == 7u) {
                let quad = vertex_index / 6u;
                let corner = corner_map[vertex_index % 6u];
                source = q.basev + quad * 4u + corner;
            } else {
                source = q.basev + vertex_index;
            }
            let base = source * 9u;
            let local = vec3<f32>(verts.items[base], verts.items[base + 1u], verts.items[base + 2u]);
            // Full projectionÂ·modelview replication, composed CPU-side per
            // draw: mods reconfigure both matrices for their own content
            // (minimap widgets scale through the projection), so the floor
            // cannot assume vanilla's ortho the way the semantic paths do.
            var out: VOut;
            out.clip = q.m0 * local.x + q.m1 * local.y + q.m2 * local.z + q.m3;
            // Fixed-function fog, per vertex like GL's: under a perspective
            // projection clip w is the eye-space depth, GL's fog coordinate.
            // pad0 is the draw's GL_FOG enable (world meshes only).
            var keep_part = 1.0;
            let fog_mode = u32(viewport.fog.x);
            if (q.pad0 != 0u && fog_mode != 0u) {
                let dist = abs(out.clip.w);
                if (fog_mode == 1u) {
                    keep_part = (viewport.fog.z - dist) / max(viewport.fog.z - viewport.fog.y, 0.0001);
                } else if (fog_mode == 2u) {
                    keep_part = exp(-viewport.fog.w * dist);
                } else {
                    let k = viewport.fog.w * dist;
                    keep_part = exp(-k * k);
                }
            }
            // pad0 == 2: the draw's fog colour is black (additive layers).
            out.fog = vec4<f32>(select(viewport.fog_color.rgb, vec3<f32>(0.0), q.pad0 == 2u),
                    clamp(keep_part, 0.0, 1.0));
            // GL's NDC z is [-w, w], wgpu's [0, w]: remap so depth comparisons
            // and clipping match the captured fixed-function state exactly.
            // Monotonic either way, so depth ordering is preserved even where
            // w varies (GUI content is ortho â€” w=1 â€” in practice).
            out.clip.z = (out.clip.z + out.clip.w) * 0.5;
            out.alphaRef = q.alphaRef;
            out.alphaFunc = q.alphaFunc;
            // Homogeneous texture coordinate: q is 1 except for generated,
            // projective coordinates; the fragment stage divides.
            out.uvq = vec3<f32>(verts.items[base + 3u], verts.items[base + 4u], verts.items[base + 8u]);
            // Unit-1 texture coordinates, texture-matrix-transformed CPU-side
            // at emission. When the unit is disabled the op binds the white
            // fallback, so the modulate multiply below is the identity.
            out.uv1 = vec2<f32>(verts.items[base + 6u], verts.items[base + 7u]);
            let packed = bitcast<u32>(verts.items[base + 5u]);
            let vcolor = vec4<f32>(
                f32(packed & 0xffu) / 255.0,
                f32((packed >> 8u) & 0xffu) / 255.0,
                f32((packed >> 16u) & 0xffu) / 255.0,
                f32((packed >> 24u) & 0xffu) / 255.0);
            let modulation = vec4<f32>(
                f32(q.color & 0xffu) / 255.0,
                f32((q.color >> 8u) & 0xffu) / 255.0,
                f32((q.color >> 16u) & 0xffu) / 255.0,
                f32((q.color >> 24u) & 0xffu) / 255.0);
            out.color = vcolor * modulation;
            return out;
        }

        @fragment
        fn fs(input: VOut) -> @location(0) vec4<f32> {
            var color = textureSample(tex, tex_sam, input.uvq.xy / input.uvq.z) * input.color
                    * textureSample(tex1, tex_sam, input.uv1);
            // Fixed-function alpha test, replicated per draw: alphaFunc is the
            // raw GL enum (512 NEVER .. 519 ALWAYS, 0 disables). The common
            // case in mods is GREATER â€” the minimap's circle mask included.
            if (input.alphaFunc != 0u) {
                let a = color.a;
                let r = input.alphaRef;
                var keep = true;
                switch input.alphaFunc {
                    case 512u: { keep = false; }
                    case 513u: { keep = a < r; }
                    case 514u: { keep = a == r; }
                    case 515u: { keep = a <= r; }
                    case 516u: { keep = a > r; }
                    case 517u: { keep = a != r; }
                    case 518u: { keep = a >= r; }
                    default: { keep = true; }
                }
                if (!keep) {
                    discard;
                }
            }
            return vec4<f32>(mix(input.fog.rgb, color.rgb, input.fog.a), color.a);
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
    private int meshCapacity = START_MESHES;
    private int vertexCapacity = START_VERTICES;
    private final MemorySegment[] samplers = new MemorySegment[64];
    private final MemorySegment pipeline;
    private final MemorySegment dynamicOffsets;
    /** Per texture pair, one group per sampler state (index = the 6 sampler
     * bits). The sampler is part of the group, and a texture's GL sampler
     * parameters change after its first draw (a mod setting clamp on its
     * tiles): a group cached by texture alone kept the first sampler forever. */
    private final Map<Long, MemorySegment[]> bindGroups = new HashMap<>();
    private boolean closed;
    private int meshCount;
    private int vertexCount;
    private int[] drawVerts = new int[START_MESHES];
    /** 4 ints per mesh â€” x y w h in surface pixels, top-left origin; x = -1
     * means unscissored. GL scissor state replicated per draw. */
    private int[] drawScissor = new int[START_MESHES * 4];
    /** Same layout for the GL viewport â€” mods render widgets into small
     * viewports with matching ortho projections (minimap), and without
     * replication their content blows up to the full surface. */
    private int[] drawViewport = new int[START_MESHES * 4];
    /** Per-draw depth-state key for pipeline variant selection in the draw
     * loop â€” see {@link #pipelineFor}. */
    private int[] drawState = new int[START_MESHES];
    private int surfaceWidth;
    private int surfaceHeight;

    public MeshPipeline(MemorySegment device, MemorySegment queue, Arena arena, int surfaceFormat) {
        this.device = device;
        this.arena = arena;
        instanceRing = new GpuRingBuffer(device, queue, arena, START_MESHES * MESH_INSTANCE_BYTES, 3,
                Wgpu.BUFFER_USAGE_STORAGE, "item instances");
        vertexRing = new GpuRingBuffer(device, queue, arena, START_VERTICES * VERTEX_FLOATS * 4, 3,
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

        // Group 1: texture + sampler Ã¢â‚¬â€ same shape as the textured-rect pipeline.
        MemorySegment entries1 = arena.allocate(entryStride * 3).fill((byte) 0);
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
        // Unit-1 texture (the lightmap in practice): modulated onto unit 0's
        // output exactly like fixed-function multitexturing. Shares the
        // sampler — per-unit sampler state is a noted fidelity gap.
        MemorySegment texture1Entry = entries1.asSlice(entryStride * 2, WGPUBindGroupLayoutEntry.layout());
        WGPUBindGroupLayoutEntry.binding(texture1Entry, 2);
        WGPUBindGroupLayoutEntry.visibility(texture1Entry, Wgpu.SHADER_STAGE_FRAGMENT);
        MemorySegment texture1Layout = WGPUBindGroupLayoutEntry.texture(texture1Entry);
        WGPUTextureBindingLayout.sampleType(texture1Layout, WebGPU.WGPUTextureSampleType_Float());
        WGPUTextureBindingLayout.viewDimension(texture1Layout, WebGPU.WGPUTextureViewDimension_2D());
        MemorySegment layout1Descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(layout1Descriptor, 3);
        WGPUBindGroupLayoutDescriptor.entries(layout1Descriptor, entries1);
        layout1 = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, layout1Descriptor), "mesh layout1");

        MemorySegment layouts = arena.allocate(16);
        layouts.set(ValueLayout.ADDRESS, 0, layout0);
        layouts.set(ValueLayout.ADDRESS, 8, layout1);
        MemorySegment pipelineLayoutDescriptor = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineLayoutDescriptor, 2);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineLayoutDescriptor, layouts);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineLayoutDescriptor),
                "mesh pipeline layout");

        bindGroup0 = createBindGroup0();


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

        MemorySegment depthStencil = Wgpu.depthOff(arena);
        pipeline = createPipeline(vertex, primitive, multisample, fragment, depthStencil, "mesh pipeline");
        this.surfaceFormat = surfaceFormat;
        this.vertexState = vertex;
        this.primitiveState = primitive;
        this.multisampleState = multisample;
        this.shaderModule = shader;
        dynamicOffsets = arena.allocate(12, 4);
    }

    /** Same pipeline assembly with a caller's depth-stencil block â€” the depth
     * variants differ only in the compare/write state. */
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

    /** Depth-state variants, lazily created: key is depthFunc ordinal (0-7,
     * GL_NEVER..GL_ALWAYS minus 0x200) | write bit 3 | test bit 4. Key 0 is
     * the default depth-off pipeline (compare always, no write) â€” most GUI
     * content. Mods that depth-test their widget geometry (the minimap's
     * circular clip is a depth mask) get exact replication. */
    private final java.util.HashMap<Integer, MemorySegment> variants = new java.util.HashMap<>();
    private int surfaceFormat;
    private MemorySegment shaderModule;
    private MemorySegment vertexState;
    private MemorySegment primitiveState;
    private MemorySegment multisampleState;

    /** State-keyed variant pipelines. Key layout: bits 0-2 depthFunc ordinal,
     * bit 3 depth write, bit 4 depth test; bits 5-8/9-12/13-16/17-20 the
     * srcRGB/dstRGB/srcA/dstA blend factor ordinals; bit 21 blend disabled;
     * bits 22-25 color-mask-off (r,g,b,a â€” 1 = channel masked off). Mods
     * reconfigure all of this per widget â€” the minimap's circular clip is a
     * depth mask drawn with color writes off â€” so the floor replicates the
     * combination exactly rather than assuming vanilla's alpha blend. */
    private MemorySegment pipelineFor(int stateKey) {
        if (stateKey == 0) {
            return pipeline;
        }
        MemorySegment existing = variants.get(stateKey);
        if (existing != null) {
            return existing;
        }
        long began = System.nanoTime();
        int compare = compareFor(stateKey & 7);
        boolean write = (stateKey & 8) != 0;
        boolean depthTest = (stateKey & 16) != 0;
        MemorySegment depthStencil = depthTest ? Wgpu.depthOn(arena, compare, write) : Wgpu.depthOff(arena);

        MemorySegment target = arena.allocate(WGPUColorTargetState.layout()).fill((byte) 0);
        WGPUColorTargetState.format(target, surfaceFormat);
        int maskOff = (stateKey >> 22) & 0xf;
        long writeMask = 0;
        if ((maskOff & 1) == 0) writeMask |= 1;
        if ((maskOff & 2) == 0) writeMask |= 2;
        if ((maskOff & 4) == 0) writeMask |= 4;
        if ((maskOff & 8) == 0) writeMask |= 8;
        WGPUColorTargetState.writeMask(target, writeMask);
        if ((stateKey & (1 << 21)) == 0) {
            MemorySegment blend = arena.allocate(WGPUBlendState.layout()).fill((byte) 0);
            MemorySegment blendColor = WGPUBlendState.color(blend);
            WGPUBlendComponent.operation(blendColor, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(blendColor, blendFactorFor((stateKey >> 5) & 0xf));
            WGPUBlendComponent.dstFactor(blendColor, blendFactorFor((stateKey >> 9) & 0xf));
            MemorySegment blendAlpha = WGPUBlendState.alpha(blend);
            WGPUBlendComponent.operation(blendAlpha, WebGPU.WGPUBlendOperation_Add());
            WGPUBlendComponent.srcFactor(blendAlpha, blendFactorFor((stateKey >> 13) & 0xf));
            WGPUBlendComponent.dstFactor(blendAlpha, blendFactorFor((stateKey >> 17) & 0xf));
            WGPUColorTargetState.blend(target, blend);
        }
        MemorySegment fragment = arena.allocate(WGPUFragmentState.layout()).fill((byte) 0);
        WGPUFragmentState.module(fragment, shaderModule);
        WGPUFragmentState.entryPoint(fragment, Wgpu.stringView(arena, "fs"));
        WGPUFragmentState.targetCount(fragment, 1);
        WGPUFragmentState.targets(fragment, target);

        MemorySegment created = createPipeline(vertexState, primitiveState, multisampleState, fragment,
                depthStencil, "mesh pipeline variant" + stateKey);
        variants.put(stateKey, created);
        Warmup.pipelineCreated("mesh", stateKey, System.nanoTime() - began);
        return created;
    }

    /** Compiles the variants earlier sessions needed, at start-up. */
    public void warm() {
        for (long key : Warmup.pipelineKeys("mesh")) {
            try {
                pipelineFor((int) key);
            } catch (RuntimeException stale) {
                // A key from another build: skipped, recompiled on demand.
            }
        }
    }

    /** wgpu blend factor for a 4-bit ordinal from the mesh key (GL mapping:
     * 0/1 = ZERO/ONE, 2-10 = 0x300-0x308, 11-14 = the constant family).
     * Constant factors read the pass blend constant, which the probe leaves
     * at default â€” rare in mod GUIs; noted as a fidelity gap. */
    private static int blendFactorFor(int ordinal) {
        return switch (ordinal) {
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
            case 11 -> WebGPU.WGPUBlendFactor_Constant();
            case 12 -> WebGPU.WGPUBlendFactor_OneMinusConstant();
            case 13 -> WebGPU.WGPUBlendFactor_Constant();
            case 14 -> WebGPU.WGPUBlendFactor_OneMinusConstant();
            default -> WebGPU.WGPUBlendFactor_One();
        };
    }

    /** wgpu compare constant for a GL depth-func ordinal (GL enum minus 0x200). */
    private static int compareFor(int ordinal) {
        return switch (ordinal) {
            case 0 -> WebGPU.WGPUCompareFunction_Never();
            case 1 -> WebGPU.WGPUCompareFunction_Less();
            case 2 -> WebGPU.WGPUCompareFunction_Equal();
            case 3 -> WebGPU.WGPUCompareFunction_LessEqual();
            case 4 -> WebGPU.WGPUCompareFunction_Greater();
            case 5 -> WebGPU.WGPUCompareFunction_NotEqual();
            case 6 -> WebGPU.WGPUCompareFunction_GreaterEqual();
            default -> WebGPU.WGPUCompareFunction_Always();
        };
    }

    private MemorySegment createShader() {
        MemorySegment wgsl = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        MemorySegment chain = WGPUShaderSourceWGSL.chain(wgsl);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(wgsl, Wgpu.stringView(arena, WGSL));
        MemorySegment moduleDescriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(moduleDescriptor, wgsl);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, moduleDescriptor), "mesh shader");
    }

    /** One bind group per texture pair: unit 0 is the draw's own texture,
     * unit 1 the multitexture lightmap (or the white fallback when the unit
     * is disabled). Keyed on both GL ids since the lightmap pairing varies
     * per draw. */
    private MemorySegment samplerFor(int flags) {
        // Filtering and wrap both follow the captured GL state: vanilla tiles
        // the dirt background of every options/loading screen with GL_REPEAT
        // (UVs run to width / 32), which a clamped sampler smears into streaks.
        int key = flags & 0x3f;
        MemorySegment existing = samplers[key];
        if (existing != null) {
            return existing;
        }
        MemorySegment descriptor = arena.allocate(WGPUSamplerDescriptor.layout()).fill((byte) 0);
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
        MemorySegment created = Wgpu.require(WebGPU.wgpuDeviceCreateSampler(device, descriptor), "mesh sampler");
        samplers[key] = created;
        return created;
    }

    private static int addressMode(int wrap) {
        return switch (wrap) {
            case 1 -> WebGPU.WGPUAddressMode_ClampToEdge();
            case 2 -> WebGPU.WGPUAddressMode_MirrorRepeat();
            default -> WebGPU.WGPUAddressMode_Repeat();
        };
    }

    /** {@code samplerFlags} is the unit-0 texture's captured GL sampler state
     * (bit 0 min linear, bit 1 mag linear, bits 2-3 wrap S, 4-5 wrap T);
     * unit 1 shares it. */
    public MemorySegment bindGroupFor(int glId0, int glId1, MemorySegment view0, MemorySegment view1, int samplerFlags) {
        long key = ((long) glId0 << 32) | (glId1 & 0xffffffffL);
        int samplerKey = samplerFlags & 0x3f;
        MemorySegment[] bySampler = bindGroups.computeIfAbsent(key, unused -> new MemorySegment[64]);
        MemorySegment existing = bySampler[samplerKey];
        if (existing != null) {
            return existing;
        }
        // Scratch-built: groups are dropped and rebuilt whenever a texture is
        // invalidated (the lightmap, every frame), and the pipeline arena only
        // frees at shutdown.
        MemorySegment created = GpuBuild.group(device, layout1, "mesh tex group", GpuBuild.Bind.view(view0),
                GpuBuild.Bind.sampler(samplerFor(samplerFlags)), GpuBuild.Bind.view(view1));
        bySampler[samplerKey] = created;
        return created;
    }

    public void forget(int glId) {
        // Keys are texture pairs — a texture can sit in either slot, so drop
        // every group that references it.
        long hi = (long) glId << 32;
        long lo = glId & 0xffffffffL;
        bindGroups.entrySet().removeIf(entry -> {
            long key = entry.getKey();
            if ((key & 0xffffffff00000000L) == hi || (key & 0xffffffffL) == lo) {
                releaseAll(entry.getValue());
                return true;
            }
            return false;
        });
    }

    private static void releaseAll(MemorySegment[] groups) {
        for (MemorySegment group : groups) {
            if (group != null) {
                WebGPU.wgpuBindGroupRelease(group);
            }
        }
    }

    public void beginFrame() {
        meshCount = 0;
        vertexCount = 0;
    }

    public int meshCount() {
        return meshCount;
    }

    /** Queues one tessellator draw's canonical vertices: {@code canonical} is
     * pos3 uv2 colorBits per vertex ({@code verts} vertices, stride 6 floats).
     * The transform rows map model space to screen x/y â€” x' = rxÂ·(x,y,z,1).
     * {@code rgba} is the modulation, r in bits 0..7; {@code mode} is the GL
     * draw mode (7 quads, 4 triangles). Returns false when the frame batch is
     * full â€” the draw is simply missing for one frame, exactly like the other
     * pipelines' bounds. */
    private MemorySegment createBindGroup0() {
        try (Arena scratch = Arena.ofConfined()) {
            long bindStride = WGPUBindGroupEntry.layout().byteSize();
            MemorySegment bindings = scratch.allocate(bindStride * 3).fill((byte) 0);
            MemorySegment viewportBinding = bindings.asSlice(0, WGPUBindGroupEntry.layout());
            WGPUBindGroupEntry.binding(viewportBinding, 0);
            WGPUBindGroupEntry.buffer(viewportBinding, viewportRing.buffer());
            WGPUBindGroupEntry.offset(viewportBinding, 0);
            WGPUBindGroupEntry.size(viewportBinding, 48);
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
            WGPUBindGroupDescriptor.layout(bindGroup0Descriptor, layout0);
            WGPUBindGroupDescriptor.entryCount(bindGroup0Descriptor, 3);
            WGPUBindGroupDescriptor.entries(bindGroup0Descriptor, bindings);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, bindGroup0Descriptor), "mesh group0");
        }
    }

    /** Grows the mesh and/or vertex batch (at least doubling) so one more mesh
     * of {@code verts} vertices fits; staged data survives and the bind group
     * is rebuilt. False when the binding limit is reached. */
    private boolean grow(int verts) {
        int meshes = meshCount >= meshCapacity ? meshCapacity * 2 : meshCapacity;
        int vertices = vertexCapacity;
        while (vertexCount + verts > vertices) {
            vertices *= 2;
        }
        if (!instanceRing.ensure((long) meshes * MESH_INSTANCE_BYTES, MAX_SLOT_BYTES)
                || !vertexRing.ensure((long) vertices * VERTEX_FLOATS * 4, MAX_SLOT_BYTES)) {
            return false;
        }
        if (meshes != meshCapacity) {
            drawVerts = java.util.Arrays.copyOf(drawVerts, meshes);
            drawScissor = java.util.Arrays.copyOf(drawScissor, meshes * 4);
            drawViewport = java.util.Arrays.copyOf(drawViewport, meshes * 4);
            drawState = java.util.Arrays.copyOf(drawState, meshes);
        }
        meshCapacity = meshes;
        vertexCapacity = vertices;
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        bindGroup0 = createBindGroup0();
        return true;
    }

    public boolean mesh(float[] canonical, int verts, float[] mvp16, int rgba, int mode,
            boolean scissored, int sx, int sy, int sw, int sh,
            boolean viewported, int vx, int vy, int vw, int vh,
            int depthKey, int blendKey, int alphaFunc, float alphaRef) {
        return mesh(canonical, verts, mvp16, rgba, mode, scissored, sx, sy, sw, sh, viewported, vx, vy, vw, vh,
                depthKey, blendKey, alphaFunc, alphaRef, 0);
    }

    private final float[] fog = new float[8];

    /** The frame's world fog in {@code FogCapture.snapshot}'s layout; applied
     * to meshes recorded with {@code fogged}. */
    public void setFog(float[] snapshot) {
        System.arraycopy(snapshot, 0, fog, 0, 8);
    }

    public boolean mesh(float[] canonical, int verts, float[] mvp16, int rgba, int mode,
            boolean scissored, int sx, int sy, int sw, int sh,
            boolean viewported, int vx, int vy, int vw, int vh,
            int depthKey, int blendKey, int alphaFunc, float alphaRef, int fogged) {
        if ((meshCount >= meshCapacity || vertexCount + verts > vertexCapacity) && !grow(verts)) {
            return false;
        }
        long instanceAt = (long) meshCount * MESH_INSTANCE_BYTES;
        MemorySegment instances = instanceRing.staging();
        for (int i = 0; i < 16; i++) {
            instances.set(ValueLayout.JAVA_FLOAT, instanceAt + i * 4L, mvp16[i]);
        }
        instances.set(ValueLayout.JAVA_INT, instanceAt + 64, rgba);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 68, vertexCount);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 72, verts);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 76, mode);
        instances.set(ValueLayout.JAVA_FLOAT, instanceAt + 80, alphaRef);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 84, alphaFunc);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 88, fogged);
        instances.set(ValueLayout.JAVA_INT, instanceAt + 92, 0);
        drawState[meshCount] = depthKey | (blendKey << 5);
        long vertexAt = (long) vertexCount * VERTEX_FLOATS * 4;
        MemorySegment vertices = vertexRing.staging();
        MemorySegment.copy(canonical, 0, vertices, ValueLayout.JAVA_FLOAT, vertexAt, verts * VERTEX_FLOATS);
        // Quads expand 4 source vertices to 6 output indices; triangles draw
        // the stream directly. The CPU tracks each instance's draw length â€”
        // one wgpu draw per mesh, firstInstance indexes the instance slot.
        drawVerts[meshCount] = mode == 7 ? verts / 4 * 6 : verts;
        int s = meshCount * 4;
        drawScissor[s] = scissored ? sx : -1;
        drawScissor[s + 1] = sy;
        drawScissor[s + 2] = sw;
        drawScissor[s + 3] = sh;
        drawViewport[s] = viewported ? vx : -1;
        drawViewport[s + 1] = vy;
        drawViewport[s + 2] = vw;
        drawViewport[s + 3] = vh;
        vertexCount += verts;
        meshCount++;
        return true;
    }

    /** Uploads the frame's batch; returns the viewport/instance/vertex ring
     * offsets for the draw's dynamic bind offsets. */
    public long[] upload(float width, float height) {
        MemorySegment viewportStaging = viewportRing.staging();
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 0, width);
        viewportStaging.set(ValueLayout.JAVA_FLOAT, 4, height);
        for (int i = 0; i < 8; i++) {
            viewportStaging.set(ValueLayout.JAVA_FLOAT, 16 + i * 4L, fog[i]);
        }
        // Layout: mode, start, end, density, then r, g, b (the eighth value,
        // the radial flag, is not used: distance is planar).
        long viewportOffset = viewportRing.uploadNext(48);
        long instanceOffset = instanceRing.uploadNext((long) meshCount * MESH_INSTANCE_BYTES);
        long vertexOffset = vertexRing.uploadNext((long) vertexCount * VERTEX_FLOATS * 4);
        return new long[] { viewportOffset, instanceOffset, vertexOffset };
    }

    /** Mesh vertex counts vary per draw, so a run replays as one wgpu draw
     * per instance â€” firstInstance indexes the instance slot, and the shader
     * expands quads or indexes triangles by the instance's mode. */
    public void draw(MemorySegment pass, long[] offsets, MemorySegment group1, int firstMesh, int count) {
        if (count == 0) {
            return;
        }
        dynamicOffsets.set(ValueLayout.JAVA_INT, 0, (int) offsets[0]);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 4, (int) offsets[1]);
        dynamicOffsets.set(ValueLayout.JAVA_INT, 8, (int) offsets[2]);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, bindGroup0, 3, dynamicOffsets);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, group1, 0, MemorySegment.NULL);
        int currentKey = -1;
        for (int i = 0; i < count; i++) {
            int verts = drawVerts[firstMesh + i];
            if (verts > 0) {
                int key = drawState[firstMesh + i];
                if (key != currentKey) {
                    WebGPU.wgpuRenderPassEncoderSetPipeline(pass, pipelineFor(key));
                    currentKey = key;
                }
                int s = (firstMesh + i) * 4;
                if (drawScissor[s] >= 0) {
                    WebGPU.wgpuRenderPassEncoderSetScissorRect(pass, drawScissor[s], drawScissor[s + 1],
                            drawScissor[s + 2], drawScissor[s + 3]);
                } else if (scissorActive) {
                    WebGPU.wgpuRenderPassEncoderSetScissorRect(pass, 0, 0, surfaceWidth, surfaceHeight);
                }
                scissorActive = drawScissor[s] >= 0;
                if (drawViewport[s] >= 0) {
                    WebGPU.wgpuRenderPassEncoderSetViewport(pass, drawViewport[s], drawViewport[s + 1],
                            drawViewport[s + 2], drawViewport[s + 3], 0.0f, 1.0f);
                } else if (viewportActive) {
                    WebGPU.wgpuRenderPassEncoderSetViewport(pass, 0, 0, surfaceWidth, surfaceHeight, 0.0f, 1.0f);
                }
                viewportActive = drawViewport[s] >= 0;
                WebGPU.wgpuRenderPassEncoderDraw(pass, verts, 1, 0, firstMesh + i);
            }
        }
        // Never leak scissor/viewport into the other pipelines' ops: a run
        // always leaves the pass back at full surface.
        if (scissorActive) {
            WebGPU.wgpuRenderPassEncoderSetScissorRect(pass, 0, 0, surfaceWidth, surfaceHeight);
            scissorActive = false;
        }
        if (viewportActive) {
            WebGPU.wgpuRenderPassEncoderSetViewport(pass, 0, 0, surfaceWidth, surfaceHeight, 0.0f, 1.0f);
            viewportActive = false;
        }
    }

    private boolean viewportActive;

    private boolean scissorActive;

    /** The attachment's physical size, for resetting an active scissor back
     * to full-surface; the probe reconfigures it with the surface. */
    public void setSurfaceSize(int width, int height) {
        surfaceWidth = width;
        surfaceHeight = height;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (MemorySegment[] groups : bindGroups.values()) {
            releaseAll(groups);
        }
        bindGroups.clear();
        WebGPU.wgpuRenderPipelineRelease(pipeline);
        WebGPU.wgpuBindGroupRelease(bindGroup0);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout0);
        WebGPU.wgpuBindGroupLayoutRelease(layout1);
        WebGPU.wgpuShaderModuleRelease(shader);
        for (MemorySegment s : samplers) {
            if (s != null) {
                WebGPU.wgpuSamplerRelease(s);
            }
        }
        viewportRing.close();
        vertexRing.close();
        instanceRing.close();
    }
}
