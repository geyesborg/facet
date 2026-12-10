/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.javagpu.GpuBuild.Bind;
import com.rustvulkan.wgpu.WGPUBufferMapCallback;
import com.rustvulkan.wgpu.WGPUBufferMapCallbackInfo;
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferInfo;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferLayout;
import com.rustvulkan.wgpu.WGPUTexelCopyTextureInfo;
import com.rustvulkan.wgpu.WebGPU;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The frame's offscreen scene target and the pass that puts it on the surface
 * (port of {@code post.rs} and {@code screenshot.rs}).
 *
 * <p>Every frame renders into a texture the renderer owns, then one
 * fullscreen pass copies it to the swapchain image, applying the active
 * vanilla post effect ({@code shaders/post/*.json}: spectator mob vision and
 * whatever a mod loads through {@code EntityRenderer.loadShader}) on the way.
 * Owning the image is what makes the rest possible: the last presented frame
 * stays readable (F2 screenshots, with no dependence on optional surface
 * usages), and effects need no second code path.
 */
public final class PostPipeline implements AutoCloseable {
    /** Effect ids, assigned in {@code EntityCapture.postEffectId} by post file name. */
    public static final int NAUSEA = 4;
    public static final int PHOSPHOR = 15;

    private static final String WGSL = """
        // Native post-effects replacing vanilla shaders/post/*.json chains.
        // Effect ids match EntityCapture.postEffectId; params = texel, time, effect.

        struct Params {
            texel: vec2<f32>,
            time: f32,
            effect: u32,
        };

        @group(0) @binding(0) var<uniform> params: Params;
        @group(0) @binding(1) var scene_tex: texture_2d<f32>;
        @group(0) @binding(2) var samp: sampler;
        @group(0) @binding(3) var prev_tex: texture_2d<f32>;

        struct VsOut {
            @builtin(position) @invariant pos: vec4<f32>,
            @location(0) uv: vec2<f32>,
        };

        @vertex
        fn vs_main(@builtin(vertex_index) i: u32) -> VsOut {
            var p = array<vec2<f32>, 3>(
                vec2<f32>(-1.0, -1.0), vec2<f32>(3.0, -1.0), vec2<f32>(-1.0, 3.0));
            var out: VsOut;
            out.pos = vec4<f32>(p[i], 0.0, 1.0);
            out.uv = p[i] * vec2<f32>(0.5, -0.5) + vec2<f32>(0.5, 0.5);
            return out;
        }

        fn scene(uv: vec2<f32>) -> vec4<f32> {
            return textureSample(scene_tex, samp, clamp(uv, vec2<f32>(0.0), vec2<f32>(1.0)));
        }

        fn luminance(c: vec3<f32>) -> f32 {
            return dot(c, vec3<f32>(0.299, 0.587, 0.114));
        }

        fn blur9(uv: vec2<f32>, scale: f32) -> vec4<f32> {
            let t = params.texel * scale;
            var sum = scene(uv) * 0.227027;
            sum += scene(uv + vec2<f32>(t.x, 0.0)) * 0.194594;
            sum += scene(uv - vec2<f32>(t.x, 0.0)) * 0.194594;
            sum += scene(uv + vec2<f32>(0.0, t.y)) * 0.194594;
            sum += scene(uv - vec2<f32>(0.0, t.y)) * 0.194594;
            sum += scene(uv + t) * 0.054054;
            sum += scene(uv - t) * 0.054054;
            sum += scene(uv + vec2<f32>(t.x, -t.y)) * 0.054054;
            sum += scene(uv + vec2<f32>(-t.x, t.y)) * 0.054054;
            return sum / (0.227027 + 4.0 * 0.194594 + 4.0 * 0.054054);
        }

        fn sobel_edge(uv: vec2<f32>) -> f32 {
            let t = params.texel;
            var gx = 0.0;
            var gy = 0.0;
            let tl = luminance(scene(uv + vec2<f32>(-t.x, -t.y)).rgb);
            let tc = luminance(scene(uv + vec2<f32>(0.0, -t.y)).rgb);
            let tr = luminance(scene(uv + vec2<f32>(t.x, -t.y)).rgb);
            let ml = luminance(scene(uv + vec2<f32>(-t.x, 0.0)).rgb);
            let mr = luminance(scene(uv + vec2<f32>(t.x, 0.0)).rgb);
            let bl = luminance(scene(uv + vec2<f32>(-t.x, t.y)).rgb);
            let bc = luminance(scene(uv + vec2<f32>(0.0, t.y)).rgb);
            let br = luminance(scene(uv + vec2<f32>(t.x, t.y)).rgb);
            gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
            gy = -tl - 2.0 * tc - tr + bl + 2.0 * bc + br;
            return sqrt(gx * gx + gy * gy);
        }

        // The unchanged frame: one texture sample per pixel. Its own entry
        // point because fs_main's effect switch is flattened by the shader
        // compilers (every effect's samples run for every pixel, then one
        // result is selected): unnoticeable on a GPU, about half a second per
        // frame on a software adapter.
        @fragment
        fn fs_copy(in: VsOut) -> @location(0) vec4<f32> {
            return scene(in.uv);
        }

        @fragment
        fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
            var uv = in.uv;
            let t = params.texel;
            switch params.effect {
                // 1 spider: 8-fold kaleidoscope wedge fold.
                case 1u: {
                    let p = uv - vec2<f32>(0.5);
                    let r = length(p);
                    var a = atan2(p.y, p.x) + params.time * 0.02;
                    let seg = 0.7853982; // 2*pi/8
                    a = abs(abs(a) % (seg * 2.0) - seg);
                    uv = vec2<f32>(cos(a), sin(a)) * r + vec2<f32>(0.5);
                    return scene(uv);
                }
                // 2 invert (enderman vision, invert.json).
                case 2u: {
                    let c = scene(uv);
                    return vec4<f32>(vec3<f32>(1.0) - c.rgb, c.a);
                }
                // 3 creeper/green: luminance mapped into the green channel.
                case 3u: {
                    let c = scene(uv);
                    let l = luminance(c.rgb);
                    return vec4<f32>(l * 0.25, l, l * 0.25, c.a);
                }
                // 4 nausea: phosphor accumulation (updated separately) + light blur.
                case 4u: {
                    return blur9(uv, 1.5);
                }
                // 5 desaturate.
                case 5u: {
                    let c = scene(uv);
                    return vec4<f32>(mix(c.rgb, vec3<f32>(luminance(c.rgb)), 0.8), c.a);
                }
                // 6 sobel edge detect.
                case 6u: {
                    let e = sobel_edge(uv);
                    return vec4<f32>(vec3<f32>(e), 1.0);
                }
                // 7 flip.
                case 7u: {
                    return scene(vec2<f32>(uv.x, 1.0 - uv.y));
                }
                // 8 wobble.
                case 8u: {
                    let shift = sin(uv.y * 50.0 + params.time * 8.0) * 0.008;
                    return scene(uv + vec2<f32>(shift, 0.0));
                }
                // 9 bumpy: emboss-style local distortion.
                case 9u: {
                    let c = scene(uv);
                    let dx = luminance(scene(uv + vec2<f32>(t.x, 0.0)).rgb)
                            - luminance(scene(uv - vec2<f32>(t.x, 0.0)).rgb);
                    let dy = luminance(scene(uv + vec2<f32>(0.0, t.y)).rgb)
                            - luminance(scene(uv - vec2<f32>(0.0, t.y)).rgb);
                    let shade = 0.5 + (dx - dy) * 8.0;
                    return vec4<f32>(vec3<f32>(luminance(c.rgb) * shade), c.a);
                }
                // 10 bits: posterize to 4 levels per channel.
                case 10u: {
                    let c = scene(uv);
                    return vec4<f32>(floor(c.rgb * 4.0 + 0.5) / 4.0, c.a);
                }
                // 11 ntsc: chroma smear + scanlines + vignette.
                case 11u: {
                    var c = scene(uv + vec2<f32>(t.x * 1.5, 0.0)).rgb;
                    let c2 = scene(uv - vec2<f32>(t.x * 1.5, 0.0)).rgb;
                    let l = luminance(c);
                    c = mix(vec3<f32>(l), c, 0.6);
                    c = mix(c, c2, 0.25);
                    let line = 0.85 + 0.15 * sin(uv.y * 900.0);
                    let d = distance(uv, vec2<f32>(0.5));
                    return vec4<f32>(c * line * (1.0 - d * 0.6), 1.0);
                }
                // 12 scan_pincushion: barrel distortion + scanlines.
                case 12u: {
                    let p = uv - vec2<f32>(0.5);
                    let r2 = dot(p, p);
                    let distorted = uv + p * r2 * 0.18;
                    let c = scene(distorted);
                    let line = 0.8 + 0.2 * sin(uv.y * 700.0);
                    return vec4<f32>(c.rgb * line, c.a);
                }
                // 13 deconverge: per-channel radial offsets.
                case 13u: {
                    let p = uv - vec2<f32>(0.5);
                    let off = p * 0.006;
                    return vec4<f32>(
                        scene(uv + off).r,
                        scene(uv).g,
                        scene(uv - off).b,
                        1.0);
                }
                // 14 blur.
                case 14u: {
                    return blur9(uv, 2.0);
                }
                // 15 phosphor accumulator: new = scene*0.35 + prev*0.65 (trails).
                case 15u: {
                    let c = scene(uv);
                    let prev = textureSample(prev_tex, samp, uv);
                    return vec4<f32>(mix(c.rgb, prev.rgb, 0.65), 1.0);
                }
                // 16 notch: wobble + scanlines + desaturate-tint.
                case 16u: {
                    let shift = sin(uv.y * 40.0 + params.time * 5.0) * 0.006;
                    let c = scene(uv + vec2<f32>(shift, 0.0));
                    let l = luminance(c.rgb);
                    let line = 0.8 + 0.2 * sin(uv.y * 800.0 + params.time * 30.0);
                    return vec4<f32>(mix(c.rgb, vec3<f32>(l, l * 0.9, l * 0.8), 0.5) * line, c.a);
                }
                // 17 outline: brighten edges over dimmed scene.
                case 17u: {
                    let e = sobel_edge(uv);
                    let c = scene(uv);
                    return vec4<f32>(min(c.rgb * 0.4 + vec3<f32>(e), vec3<f32>(1.0)), c.a);
                }
                // 18 blobs: soft radial lens distortion.
                case 18u: {
                    let p = uv - vec2<f32>(0.5);
                    let w = 1.0 + sin(radians(dot(p, p) * 900.0 + params.time)) * 0.02;
                    return scene(uv + p * (w - 1.0) * 4.0);
                }
                // 19 art: posterize + warm hue push.
                case 19u: {
                    let c = scene(uv);
                    let q = floor(c.rgb * 6.0 + 0.5) / 6.0;
                    return vec4<f32>(q * vec3<f32>(1.1, 1.0, 0.9), c.a);
                }
                // 20 antialias/fxaa: small 4-tap blur.
                case 20u: {
                    var sum = scene(uv) * 0.4;
                    sum += scene(uv + vec2<f32>(t.x, 0.0)) * 0.15;
                    sum += scene(uv - vec2<f32>(t.x, 0.0)) * 0.15;
                    sum += scene(uv + vec2<f32>(0.0, t.y)) * 0.15;
                    sum += scene(uv - vec2<f32>(0.0, t.y)) * 0.15;
                    return sum;
                }
                // 21 color_convolve: mild saturation boost.
                case 21u: {
                    let c = scene(uv);
                    let l = luminance(c.rgb);
                    return vec4<f32>(mix(vec3<f32>(l), c.rgb, 1.4), c.a);
                }
                // 22 outline composite: scene + soft blur of the silhouette mask
                // (slot 3). The mask already carries the team colours.
                case 22u: {
                    let c = scene(uv);
                    var m = textureSample(prev_tex, samp, uv).rgb * 2.0;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, -t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, -t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, 0.0) * 3.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, 0.0) * 3.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(0.0, -t.y) * 3.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(0.0, t.y) * 3.0).rgb;
                    m /= 10.0;
                    return vec4<f32>(min(c.rgb + m, vec3<f32>(1.0)), c.a);
                }
                // 23 outline glow alone: a soft blur of the silhouette mask
                // (bound in both texture slots), blended additively over the
                // scene by the pipeline, so the target is never sampled.
                case 23u: {
                    var m = textureSample(prev_tex, samp, uv).rgb * 2.0;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, -t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, -t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, t.y) * 2.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(-t.x, 0.0) * 3.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(t.x, 0.0) * 3.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(0.0, -t.y) * 3.0).rgb;
                    m += textureSample(prev_tex, samp, uv + vec2<f32>(0.0, t.y) * 3.0).rgb;
                    // Only outside the silhouette: the mask's own alpha cuts
                    // the inside away, leaving a ring like vanilla's outline
                    // instead of a filled shape.
                    let inside = textureSample(prev_tex, samp, uv).a;
                    return vec4<f32>(min(m / 10.0 * 2.5, vec3<f32>(1.0)) * (1.0 - inside), 1.0);
                }
                default: {
                    return scene(uv);
                }
            }
        }
        """;

    private static final long FRAGMENT = Wgpu.SHADER_STAGE_FRAGMENT;
    private static final long TARGET_USAGE = Wgpu.TEXTURE_USAGE_RENDER_ATTACHMENT
            | Wgpu.TEXTURE_USAGE_TEXTURE_BINDING | Wgpu.TEXTURE_USAGE_COPY_SRC;

    private final MemorySegment device;
    private final MemorySegment queue;
    private final int format;
    private final MemorySegment shader;
    private final MemorySegment layout;
    private final MemorySegment pipelineLayout;
    private final MemorySegment pipeline;
    /** The plain copy of the scene onto the target (no effect). */
    private final MemorySegment copyPipeline;
    private final MemorySegment sampler;
    /** One parameter block per pass role. Queue writes all land before the
     * frame's command buffer runs, so passes of one frame cannot share a
     * block (the Rust original rewrote one buffer between passes, leaving
     * every pass of a multi-pass effect with the last value). */
    private final MemorySegment paramsMain;
    private final MemorySegment paramsAccumulate;
    private final MemorySegment paramsBlur;
    private final MemorySegment paramsBlit;
    private final Arena stagingArena = Arena.ofShared();
    private final MemorySegment staging = stagingArena.allocate(16, 4);
    private final long startNanos = System.nanoTime();

    /** Glowing-entity silhouettes (team colours on transparent black), and
     * the additive pass that puts their blurred glow on the scene. */
    private final MemorySegment outlinePipeline;
    private final MemorySegment paramsOutline;
    private MemorySegment mask = MemorySegment.NULL;
    private MemorySegment maskView = MemorySegment.NULL;
    private MemorySegment maskGroup = MemorySegment.NULL;
    private MemorySegment scene = MemorySegment.NULL;
    private MemorySegment sceneView = MemorySegment.NULL;
    private MemorySegment sceneGroup = MemorySegment.NULL;
    /** Ping-pong accumulation pair for phosphor-family effects, created on first use. */
    private final MemorySegment[] accum = { MemorySegment.NULL, MemorySegment.NULL };
    private final MemorySegment[] accumView = { MemorySegment.NULL, MemorySegment.NULL };
    /** scene + previous accumulator into accum[i]. */
    private final MemorySegment[] accumulateGroup = { MemorySegment.NULL, MemorySegment.NULL };
    /** accum[i] blurred into the other one (nausea). */
    private final MemorySegment[] blurGroup = { MemorySegment.NULL, MemorySegment.NULL };
    /** accum[i] onto the surface. */
    private final MemorySegment[] blitGroup = { MemorySegment.NULL, MemorySegment.NULL };
    private static final java.util.List<Arena> PENDING_STUBS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private int accumWrite;
    private int width;
    private int height;
    private boolean closed;

    public PostPipeline(MemorySegment device, MemorySegment queue, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        this.format = surfaceFormat;
        shader = GpuBuild.shader(device, WGSL, "post shader");
        layout = GpuBuild.layout(device, "post layout", new long[] { FRAGMENT, FRAGMENT, FRAGMENT, FRAGMENT },
                new int[] { GpuBuild.UNIFORM, GpuBuild.TEXTURE, GpuBuild.SAMPLER, GpuBuild.TEXTURE });
        pipelineLayout = GpuBuild.pipelineLayout(device, "post pipeline layout", layout);
        pipeline = GpuBuild.pipeline(device, "post pipeline", pipelineLayout, shader, "vs_main", "fs_main",
                surfaceFormat, GpuBuild.BLEND_NONE, GpuBuild.WRITE_ALL, false);
        copyPipeline = GpuBuild.pipeline(device, "post copy pipeline", pipelineLayout, shader, "vs_main", "fs_copy",
                surfaceFormat, GpuBuild.BLEND_NONE, GpuBuild.WRITE_ALL, false);
        sampler = GpuBuild.sampler(device, true, false, "post sampler");
        long usage = Wgpu.BUFFER_USAGE_UNIFORM | Wgpu.BUFFER_USAGE_COPY_DST;
        paramsMain = GpuBuild.buffer(device, 16, usage, "post params");
        paramsAccumulate = GpuBuild.buffer(device, 16, usage, "post accumulate params");
        paramsBlur = GpuBuild.buffer(device, 16, usage, "post blur params");
        paramsBlit = GpuBuild.buffer(device, 16, usage, "post blit params");
        paramsOutline = GpuBuild.buffer(device, 16, usage, "post outline params");
        outlinePipeline = GpuBuild.pipeline(device, "post outline pipeline", pipelineLayout, shader, "vs_main",
                "fs_main", surfaceFormat, GpuBuild.BLEND_ADD, GpuBuild.WRITE_COLOR, false);
    }

    /** The silhouette target the outline replay draws into (same size and
     * format as the scene), or NULL before the first resize. */
    public MemorySegment maskView() {
        return maskView;
    }

    /** Adds the blurred silhouette mask onto the scene (vanilla composites the
     * glow after the world and before the GUI). Its own pass: the caller must
     * not have a pass open on the scene. */
    public void outline(MemorySegment encoder) {
        if (scene.equals(MemorySegment.NULL) || maskGroup.equals(MemorySegment.NULL)) {
            return;
        }
        params(paramsOutline, 23);
        MemorySegment pass = GpuBuild.colorPass(encoder, sceneView, false);
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, outlinePipeline);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, maskGroup, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 3, 1, 0, 0);
        GpuBuild.endPass(pass);
    }

    /** Sizes the scene target to the surface. No-op when unchanged. */
    public void resize(int newWidth, int newHeight) {
        if (newWidth == width && newHeight == height && !scene.equals(MemorySegment.NULL)) {
            return;
        }
        releaseTargets();
        width = newWidth;
        height = newHeight;
        if (width <= 0 || height <= 0) {
            return;
        }
        scene = GpuBuild.texture(device, width, height, 1, format, TARGET_USAGE, "post scene");
        sceneView = Wgpu.require(WebGPU.wgpuTextureCreateView(scene, MemorySegment.NULL), "post scene view");
        sceneGroup = group(paramsMain, sceneView, sceneView);
        mask = GpuBuild.texture(device, width, height, 1, format, TARGET_USAGE, "post outline mask");
        maskView = Wgpu.require(WebGPU.wgpuTextureCreateView(mask, MemorySegment.NULL), "post outline mask view");
        maskGroup = group(paramsOutline, maskView, maskView);
    }

    /** The view the frame renders into, or NULL before the first resize. */
    public MemorySegment sceneView() {
        return sceneView;
    }

    private MemorySegment group(MemorySegment params, MemorySegment input, MemorySegment previous) {
        return GpuBuild.group(device, layout, "post group", Bind.buffer(params, 16), Bind.view(input),
                Bind.sampler(sampler), Bind.view(previous));
    }

    private void ensureAccumulators() {
        if (!accum[0].equals(MemorySegment.NULL)) {
            return;
        }
        for (int i = 0; i < 2; i++) {
            accum[i] = GpuBuild.texture(device, width, height, 1, format, TARGET_USAGE, "post accumulator");
            accumView[i] = Wgpu.require(WebGPU.wgpuTextureCreateView(accum[i], MemorySegment.NULL),
                    "post accumulator view");
        }
        for (int i = 0; i < 2; i++) {
            accumulateGroup[i] = group(paramsAccumulate, sceneView, accumView[1 - i]);
            blurGroup[i] = group(paramsBlur, accumView[i], accumView[i]);
            blitGroup[i] = group(paramsBlit, accumView[i], sceneView);
        }
        accumWrite = 0;
    }

    private void params(MemorySegment buffer, int effect) {
        staging.set(ValueLayout.JAVA_FLOAT, 0, 1.0F / width);
        staging.set(ValueLayout.JAVA_FLOAT, 4, 1.0F / height);
        staging.set(ValueLayout.JAVA_FLOAT, 8, (float) ((System.nanoTime() - startNanos) * 1e-9));
        staging.set(ValueLayout.JAVA_INT, 12, effect);
        WebGPU.wgpuQueueWriteBuffer(queue, buffer, 0, staging, 16);
    }

    private void fullscreen(MemorySegment encoder, MemorySegment target, MemorySegment group) {
        fullscreen(encoder, target, group, pipeline);
    }

    private void fullscreen(MemorySegment encoder, MemorySegment target, MemorySegment group,
            MemorySegment with) {
        MemorySegment pass = GpuBuild.colorPass(encoder, target, true);
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, with);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, group, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 3, 1, 0, 0);
        GpuBuild.endPass(pass);
    }

    /** Records the scene onto {@code target} (the surface view) through
     * {@code effect} (0 = unchanged). */
    public void present(MemorySegment encoder, MemorySegment target, int effect) {
        if (scene.equals(MemorySegment.NULL)) {
            return;
        }
        if (effect != NAUSEA && effect != PHOSPHOR) {
            params(paramsMain, effect);
            fullscreen(encoder, target, sceneGroup, effect == 0 ? copyPipeline : pipeline);
            return;
        }
        ensureAccumulators();
        int write = accumWrite;
        params(paramsAccumulate, PHOSPHOR);
        fullscreen(encoder, accumView[write], accumulateGroup[write]);
        int source = write;
        if (effect == NAUSEA) {
            params(paramsBlur, NAUSEA);
            fullscreen(encoder, accumView[1 - write], blurGroup[write]);
            source = 1 - write;
        }
        params(paramsBlit, 0);
        fullscreen(encoder, target, blitGroup[source], copyPipeline);
        accumWrite = 1 - write;
    }

    /** The last frame rendered into the scene target as {@code 0xRRGGBB} rows,
     * top row first, with {@code [width, height]} in {@code size}; null when
     * nothing was rendered yet or the surface format is not 8-bit RGBA/BGRA.
     * Blocks the caller for one GPU round trip (F2 screenshots only). */
    public int[] readScene(MemorySegment instance, int[] size) {
        boolean bgra = format == WebGPU.WGPUTextureFormat_BGRA8Unorm()
                || format == WebGPU.WGPUTextureFormat_BGRA8UnormSrgb();
        boolean rgba = format == WebGPU.WGPUTextureFormat_RGBA8Unorm()
                || format == WebGPU.WGPUTextureFormat_RGBA8UnormSrgb();
        if (scene.equals(MemorySegment.NULL) || !bgra && !rgba) {
            return null;
        }
        int w = width;
        int h = height;
        long paddedRow = (w * 4L + 255) & ~255L;
        long bytes = paddedRow * h;
        MemorySegment readback = GpuBuild.buffer(device, bytes,
                Wgpu.BUFFER_USAGE_MAP_READ | Wgpu.BUFFER_USAGE_COPY_DST, "screenshot readback");
        // The map callback's stub must outlive the request: an automatic arena
        // (collected only once unreachable) rather than a scope that could
        // close while a timed-out request is still pending inside wgpu.
        Arena stubs = Arena.ofAuto();
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment source = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(source, scene);
            WGPUTexelCopyTextureInfo.aspect(source, WebGPU.WGPUTextureAspect_All());
            MemorySegment destination = scratch.allocate(WGPUTexelCopyBufferInfo.layout()).fill((byte) 0);
            MemorySegment rows = WGPUTexelCopyBufferInfo.layout(destination);
            WGPUTexelCopyBufferLayout.bytesPerRow(rows, (int) paddedRow);
            WGPUTexelCopyBufferLayout.rowsPerImage(rows, h);
            WGPUTexelCopyBufferInfo.buffer(destination, readback);
            MemorySegment extent = scratch.allocate(WGPUExtent3D.layout()).fill((byte) 0);
            WGPUExtent3D.width(extent, w);
            WGPUExtent3D.height(extent, h);
            WGPUExtent3D.depthOrArrayLayers(extent, 1);
            MemorySegment encoder = Wgpu.require(WebGPU.wgpuDeviceCreateCommandEncoder(device, MemorySegment.NULL),
                    "screenshot encoder");
            WebGPU.wgpuCommandEncoderCopyTextureToBuffer(encoder, source, destination, extent);
            MemorySegment commandBuffer = WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL);
            WebGPU.wgpuCommandEncoderRelease(encoder);
            MemorySegment commands = scratch.allocate(ValueLayout.ADDRESS);
            commands.set(ValueLayout.ADDRESS, 0, commandBuffer);
            WebGPU.wgpuQueueSubmit(queue, 1, commands);
            WebGPU.wgpuCommandBufferRelease(commandBuffer);

            AtomicInteger status = new AtomicInteger(-1);
            MemorySegment callback = WGPUBufferMapCallback.allocate(
                    (mapStatus, message, userdata1, userdata2) -> status.set(mapStatus), stubs);
            MemorySegment callbackInfo = scratch.allocate(WGPUBufferMapCallbackInfo.layout()).fill((byte) 0);
            WGPUBufferMapCallbackInfo.mode(callbackInfo, WebGPU.WGPUCallbackMode_AllowProcessEvents());
            WGPUBufferMapCallbackInfo.callback(callbackInfo, callback);
            WebGPU.wgpuBufferMapAsync(scratch, readback, 1L, 0, bytes, callbackInfo);
            long deadline = System.nanoTime() + 2_000_000_000L;
            while (status.get() < 0 && System.nanoTime() < deadline) {
                WebGPU.wgpuInstanceProcessEvents(instance);
                WebGPU.wgpuDevicePoll(device, 0, MemorySegment.NULL);
                Thread.onSpinWait();
            }
            if (status.get() < 0) {
                // Still pending inside wgpu: its stub must stay alive for good.
                PENDING_STUBS.add(stubs);
            }
            if (status.get() != WebGPU.WGPUMapAsyncStatus_Success()) {
                return null;
            }
            MemorySegment mapped = Wgpu.require(WebGPU.wgpuBufferGetConstMappedRange(readback, 0, bytes),
                    "screenshot mapped range").reinterpret(bytes);
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                MemorySegment.copy(mapped, ValueLayout.JAVA_INT_UNALIGNED, y * paddedRow, pixels, y * w, w);
            }
            WebGPU.wgpuBufferUnmap(readback);
            // Little-endian words: BGRA bytes read as 0xAARRGGBB already.
            if (rgba) {
                for (int i = 0; i < pixels.length; i++) {
                    int p = pixels[i];
                    pixels[i] = (p & 0xFF) << 16 | (p & 0xFF00) | (p >>> 16 & 0xFF);
                }
            } else {
                for (int i = 0; i < pixels.length; i++) {
                    pixels[i] &= 0xFFFFFF;
                }
            }
            size[0] = w;
            size[1] = h;
            return pixels;
        } finally {
            // Released, not destroyed: a request that timed out is still
            // pending, and the device frees the buffer once it is resolved.
            WebGPU.wgpuBufferRelease(readback);
            java.lang.ref.Reference.reachabilityFence(stubs);
        }
    }

    private void releaseTargets() {
        release(sceneGroup, false);
        sceneGroup = MemorySegment.NULL;
        release(maskGroup, false);
        maskGroup = MemorySegment.NULL;
        if (!maskView.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureViewRelease(maskView);
            maskView = MemorySegment.NULL;
        }
        release(mask, true);
        mask = MemorySegment.NULL;
        for (int i = 0; i < 2; i++) {
            release(accumulateGroup[i], false);
            release(blurGroup[i], false);
            release(blitGroup[i], false);
            accumulateGroup[i] = blurGroup[i] = blitGroup[i] = MemorySegment.NULL;
            if (!accumView[i].equals(MemorySegment.NULL)) {
                WebGPU.wgpuTextureViewRelease(accumView[i]);
                accumView[i] = MemorySegment.NULL;
            }
            release(accum[i], true);
            accum[i] = MemorySegment.NULL;
        }
        if (!sceneView.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureViewRelease(sceneView);
            sceneView = MemorySegment.NULL;
        }
        release(scene, true);
        scene = MemorySegment.NULL;
    }

    /** Textures are released, not destroyed: a frame already submitted may
     * still reference them, and the device frees them when it is done. */
    private static void release(MemorySegment handle, boolean texture) {
        if (handle.equals(MemorySegment.NULL)) {
            return;
        }
        if (texture) {
            WebGPU.wgpuTextureRelease(handle);
        } else {
            WebGPU.wgpuBindGroupRelease(handle);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        releaseTargets();
        WebGPU.wgpuBufferRelease(paramsMain);
        WebGPU.wgpuBufferRelease(paramsAccumulate);
        WebGPU.wgpuBufferRelease(paramsBlur);
        WebGPU.wgpuBufferRelease(paramsBlit);
        WebGPU.wgpuBufferRelease(paramsOutline);
        WebGPU.wgpuRenderPipelineRelease(outlinePipeline);
        WebGPU.wgpuSamplerRelease(sampler);
        WebGPU.wgpuRenderPipelineRelease(pipeline);
        WebGPU.wgpuRenderPipelineRelease(copyPipeline);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout);
        WebGPU.wgpuShaderModuleRelease(shader);
        stagingArena.close();
    }
}
