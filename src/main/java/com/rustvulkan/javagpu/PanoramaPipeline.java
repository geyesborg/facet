/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.javagpu.GpuBuild.Bind;
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUOrigin3D;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferLayout;
import com.rustvulkan.wgpu.WGPUTexelCopyTextureInfo;
import com.rustvulkan.wgpu.WGPUTextureViewDescriptor;
import com.rustvulkan.wgpu.WebGPU;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Main-menu panorama ({@code GuiMainMenu.renderSkybox}), port of
 * {@code panorama.rs}. Vanilla's algorithm on the GPU:
 * <ul>
 * <li>{@code drawPanorama}: the six-face cube under
 * {@code gluPerspective(120, 1, .05, 10)}, 64 sub-pixel-jittered passes with
 * alpha {@code 255 / (j + 1)}, alpha written only by the first pass;</li>
 * <li>{@code rotateAndBlurSkybox} x7: copy the 256x256 target into a texture,
 * then blend three offset, rotated quads of it back over the target;</li>
 * <li>the final full-screen quad samples the copy taken by the seventh call
 * (vanilla never samples the seventh blur draw, so it is skipped).</li>
 * </ul>
 * The target is stored in GL orientation (row 0 = GL's bottom row: clip y is
 * flipped while rendering into it), so every vanilla texture coordinate that
 * samples the copy is used unchanged.
 *
 * <p>Better than vanilla where it is free: the geometry is static and lives
 * on the GPU (vanilla re-tessellates 1,536 cube vertices and reads the frame
 * back through {@code glCopyTexSubImage2D} seven times every frame), the only
 * per-frame upload is 144 bytes, and an unchanged timer redraws nothing.
 */
public final class PanoramaPipeline implements AutoCloseable {
    private static final int SIZE = 256;
    private static final int PASSES = 64;
    private static final int CUBE_QUADS = 6 * PASSES;
    private static final int BLUR_QUADS = 3;
    private static final int QUADS = CUBE_QUADS + BLUR_QUADS;
    private static final int VERTEX_BYTES = 48;
    /** Per-face cap on the 6-layer array (8x vanilla's 256): a pathological
     * pack cannot make the allocation unbounded. */
    private static final int FACE_CAP = 2048;
    private static final int FORMAT = WebGPU.WGPUTextureFormat_RGBA8Unorm();

    private static final String WGSL = """
        struct Uniforms {
            // Target clip conversion * gluPerspective(120, 1, .05, 10) * base rotation.
            projection: mat4x4<f32>,
            // Rx(pitch) * Ry(yaw) from panoramaTimer.
            rotation: mat4x4<f32>,
            // Final quad: (height, width) * 120 / max(width, height) / 256.
            crop: vec4<f32>,
        };
        // Cube: pos is the face-rotated corner, offset.xyz the pass jitter,
        // applied as vanilla's translate between the base rotation and the
        // timer rotation. Blur (offset.w = 1): pos is already a clip position.
        struct Vertex {
            pos: vec4<f32>,
            offset: vec4<f32>,
            uv: vec2<f32>,
            alpha: f32,
            layer: f32,
        };
        struct Vertices { items: array<Vertex> };

        @group(0) @binding(0) var<uniform> u: Uniforms;
        @group(0) @binding(1) var<storage, read> vertices: Vertices;
        // Blur and final passes: the previous pass's copy.
        @group(1) @binding(0) var tex: texture_2d<f32>;
        @group(1) @binding(1) var samp: sampler;
        // Cube passes: the six faces as one array texture (layer = face).
        @group(1) @binding(2) var faces: texture_2d_array<f32>;
        @group(1) @binding(3) var face_samp: sampler;

        struct VOut {
            @builtin(position) @invariant pos: vec4<f32>,
            @location(0) uv: vec2<f32>,
            @location(1) alpha: f32,
            @location(2) @interpolate(flat) layer: u32,
        };

        @vertex
        fn vs_main(@builtin(vertex_index) index: u32) -> VOut {
            let corner_map = array<u32, 6u>(0u, 1u, 2u, 0u, 2u, 3u);
            let v = vertices.items[(index / 6u) * 4u + corner_map[index % 6u]];
            var clip = v.pos;
            if v.offset.w < 0.5 {
                let eye = (u.rotation * v.pos).xyz + v.offset.xyz;
                clip = u.projection * vec4<f32>(eye, 1.0);
            }
            return VOut(clip, v.uv, v.alpha, u32(v.layer));
        }

        // renderSkybox's last draw: the whole screen, GUI corner (sx, sy) in
        // 0..1 with y down, sampling u = .5 + f1 * (1 - 2 sy), v = .5 + f2 * (1 - 2 sx).
        @vertex
        fn vs_final(@builtin(vertex_index) index: u32) -> VOut {
            let corners = array<vec2<f32>, 6u>(
                vec2<f32>(0.0, 1.0), vec2<f32>(1.0, 1.0), vec2<f32>(1.0, 0.0),
                vec2<f32>(0.0, 1.0), vec2<f32>(1.0, 0.0), vec2<f32>(0.0, 0.0));
            let s = corners[index];
            let uv = vec2<f32>(0.5 + u.crop.x * (1.0 - 2.0 * s.y), 0.5 + u.crop.y * (1.0 - 2.0 * s.x));
            return VOut(vec4<f32>(2.0 * s.x - 1.0, 1.0 - 2.0 * s.y, 0.0, 1.0), uv, 1.0, 0u);
        }

        @fragment
        fn fs_cube(v: VOut) -> @location(0) vec4<f32> {
            let c = textureSample(faces, face_samp, v.uv, v.layer);
            return vec4<f32>(c.rgb, c.a * v.alpha);
        }

        @fragment
        fn fs_blur(v: VOut) -> @location(0) vec4<f32> {
            let c = textureSample(tex, samp, v.uv);
            return vec4<f32>(c.rgb, c.a * v.alpha);
        }

        @fragment
        fn fs_final(v: VOut) -> @location(0) vec4<f32> {
            return vec4<f32>(textureSample(tex, samp, v.uv).rgb, 1.0);
        }
        """;

    private final MemorySegment device;
    private final MemorySegment queue;
    private final MemorySegment shader;
    private final MemorySegment layout0;
    private final MemorySegment copyLayout;
    private final MemorySegment faceLayout;
    private final MemorySegment copyPipelineLayout;
    private final MemorySegment facePipelineLayout;
    private final MemorySegment cubeFirst;
    private final MemorySegment cubeRest;
    private final MemorySegment blur;
    private final MemorySegment finalQuad;
    private final MemorySegment target;
    private final MemorySegment targetView;
    private final MemorySegment copy;
    private final MemorySegment copyView;
    private final MemorySegment nearest;
    private final MemorySegment linear;
    private final MemorySegment uniforms;
    private final MemorySegment vertices;
    private final MemorySegment group0;
    private final MemorySegment copyGroup;
    private final Arena stagingArena = Arena.ofShared();
    private final MemorySegment staging = stagingArena.allocate(144, 4);
    private MemorySegment faces = MemorySegment.NULL;
    private MemorySegment facesView = MemorySegment.NULL;
    private MemorySegment facesGroup = MemorySegment.NULL;
    /** Timer of the panorama the copy currently holds; NaN = none. */
    private float rendered = Float.NaN;
    private boolean closed;

    public PanoramaPipeline(MemorySegment device, MemorySegment queue, int surfaceFormat) {
        this.device = device;
        this.queue = queue;
        long vertex = Wgpu.SHADER_STAGE_VERTEX;
        long fragment = Wgpu.SHADER_STAGE_FRAGMENT;
        shader = GpuBuild.shader(device, WGSL, "panorama shader");
        layout0 = GpuBuild.layout(device, "panorama layout", new long[] { vertex, vertex },
                new int[] { GpuBuild.UNIFORM, GpuBuild.STORAGE_READ });
        copyLayout = GpuBuild.layout(device, "panorama copy layout", new long[] { fragment, fragment },
                new int[] { GpuBuild.TEXTURE, GpuBuild.SAMPLER });
        // Bindings 2 and 3; 0 and 1 stay unused in the cube passes.
        faceLayout = faceLayout(device);
        copyPipelineLayout = GpuBuild.pipelineLayout(device, "panorama copy pipeline layout", layout0, copyLayout);
        facePipelineLayout = GpuBuild.pipelineLayout(device, "panorama cube pipeline layout", layout0, faceLayout);
        // SRC_ALPHA, ONE_MINUS_SRC_ALPHA for colour; ONE, ZERO for alpha
        // (tryBlendFuncSeparate in both vanilla passes).
        int blend = GpuBuild.BLEND_ALPHA_KEEP_SRC_ALPHA;
        cubeFirst = GpuBuild.pipeline(device, "panorama cube (first pass)", facePipelineLayout, shader, "vs_main",
                "fs_cube", FORMAT, blend, GpuBuild.WRITE_ALL, false);
        cubeRest = GpuBuild.pipeline(device, "panorama cube", facePipelineLayout, shader, "vs_main", "fs_cube",
                FORMAT, blend, GpuBuild.WRITE_COLOR, false);
        blur = GpuBuild.pipeline(device, "panorama blur", copyPipelineLayout, shader, "vs_main", "fs_blur", FORMAT,
                blend, GpuBuild.WRITE_COLOR, false);
        finalQuad = GpuBuild.pipeline(device, "panorama final", copyPipelineLayout, shader, "vs_final", "fs_final",
                surfaceFormat, GpuBuild.BLEND_NONE, GpuBuild.WRITE_ALL, true);

        target = GpuBuild.texture(device, SIZE, SIZE, 1, FORMAT,
                Wgpu.TEXTURE_USAGE_RENDER_ATTACHMENT | Wgpu.TEXTURE_USAGE_COPY_SRC, "panorama target");
        targetView = Wgpu.require(WebGPU.wgpuTextureCreateView(target, MemorySegment.NULL), "panorama target view");
        copy = GpuBuild.texture(device, SIZE, SIZE, 1, FORMAT,
                Wgpu.TEXTURE_USAGE_TEXTURE_BINDING | Wgpu.TEXTURE_USAGE_COPY_DST, "panorama copy");
        copyView = Wgpu.require(WebGPU.wgpuTextureCreateView(copy, MemorySegment.NULL), "panorama copy view");
        nearest = GpuBuild.sampler(device, false, true, "panorama face sampler");
        linear = GpuBuild.sampler(device, true, true, "panorama blur sampler");
        uniforms = GpuBuild.buffer(device, 144, Wgpu.BUFFER_USAGE_UNIFORM | Wgpu.BUFFER_USAGE_COPY_DST,
                "panorama uniforms");
        float[] geometry = geometry();
        long vertexBytes = geometry.length * 4L;
        vertices = GpuBuild.buffer(device, vertexBytes, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST,
                "panorama vertices");
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment data = scratch.allocate(vertexBytes, 4);
            MemorySegment.copy(geometry, 0, data, ValueLayout.JAVA_FLOAT, 0, geometry.length);
            WebGPU.wgpuQueueWriteBuffer(queue, vertices, 0, data, vertexBytes);
        }
        group0 = GpuBuild.group(device, layout0, "panorama group", Bind.buffer(uniforms, 144),
                Bind.buffer(vertices, vertexBytes));
        copyGroup = GpuBuild.group(device, copyLayout, "panorama copy group", Bind.view(copyView),
                Bind.sampler(linear));
    }

    /** Group 1 of the cube passes: the face array at binding 2, its sampler at 3. */
    private static MemorySegment faceLayout(MemorySegment device) {
        try (Arena scratch = Arena.ofConfined()) {
            long stride = com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.layout().byteSize();
            MemorySegment entries = scratch.allocate(stride * 2).fill((byte) 0);
            MemorySegment textureEntry = entries.asSlice(0, com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.layout());
            com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.binding(textureEntry, 2);
            com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.visibility(textureEntry, Wgpu.SHADER_STAGE_FRAGMENT);
            MemorySegment texture = com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.texture(textureEntry);
            com.rustvulkan.wgpu.WGPUTextureBindingLayout.sampleType(texture, WebGPU.WGPUTextureSampleType_Float());
            com.rustvulkan.wgpu.WGPUTextureBindingLayout.viewDimension(texture,
                    WebGPU.WGPUTextureViewDimension_2DArray());
            MemorySegment samplerEntry = entries.asSlice(stride, com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.layout());
            com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.binding(samplerEntry, 3);
            com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.visibility(samplerEntry, Wgpu.SHADER_STAGE_FRAGMENT);
            com.rustvulkan.wgpu.WGPUSamplerBindingLayout.type(
                    com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry.sampler(samplerEntry),
                    WebGPU.WGPUSamplerBindingType_Filtering());
            MemorySegment descriptor = scratch.allocate(com.rustvulkan.wgpu.WGPUBindGroupLayoutDescriptor.layout())
                    .fill((byte) 0);
            com.rustvulkan.wgpu.WGPUBindGroupLayoutDescriptor.entryCount(descriptor, 2);
            com.rustvulkan.wgpu.WGPUBindGroupLayoutDescriptor.entries(descriptor, entries);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, descriptor), "panorama face layout");
        }
    }

    // -- Matrices (column-major, like GL and glam) -----------------------------

    static float[] mul(float[] a, float[] b) {
        float[] out = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2]
                        + a[12 + r] * b[c * 4 + 3];
            }
        }
        return out;
    }

    /** {@code glRotatef(degrees, x, y, z)} for a unit axis. */
    static float[] rotate(float degrees, float x, float y, float z) {
        double radians = Math.toRadians(degrees);
        float c = (float) Math.cos(radians);
        float s = (float) Math.sin(radians);
        float t = 1.0F - c;
        return new float[] {
            t * x * x + c, t * x * y + s * z, t * x * z - s * y, 0,
            t * x * y - s * z, t * y * y + c, t * y * z + s * x, 0,
            t * x * z + s * y, t * y * z - s * x, t * z * z + c, 0,
            0, 0, 0, 1,
        };
    }

    /** {@code gluPerspective} (GL clip space, z in -w..w). */
    static float[] perspective(float fovyDegrees, float aspect, float near, float far) {
        float f = (float) (1.0 / Math.tan(Math.toRadians(fovyDegrees) / 2.0));
        return new float[] {
            f / aspect, 0, 0, 0,
            0, f, 0, 0,
            0, 0, (far + near) / (near - far), -1,
            0, 0, 2.0F * far * near / (near - far), 0,
        };
    }

    /** Clip-space y flip (GL-oriented target) after the GL to wgpu depth conversion. */
    static float[] targetClip() {
        return new float[] {
            1, 0, 0, 0,
            0, -1, 0, 0,
            0, 0, 0.5F, 0,
            0, 0, 0.5F, 1,
        };
    }

    /** All panorama geometry (static): the cube pass-major ({@code pass * 6 +
     * face}, so the alpha-writing first pass and the 63 colour-only passes are
     * each one contiguous range), then the three blur quads. */
    static float[] geometry() {
        float[] out = new float[QUADS * 4 * (VERTEX_BYTES / 4)];
        int at = 0;
        float[][] faceMatrices = {
            rotate(0, 0, 1, 0), rotate(90, 0, 1, 0), rotate(180, 0, 1, 0), rotate(-90, 0, 1, 0),
            rotate(90, 1, 0, 0), rotate(-90, 1, 0, 0),
        };
        float[][] corners = { { -1, -1, 0, 0 }, { 1, -1, 1, 0 }, { 1, 1, 1, 1 }, { -1, 1, 0, 1 } };
        for (int j = 0; j < PASSES; j++) {
            float dx = ((j % 8) / 8.0F - 0.5F) / 64.0F;
            float dy = ((j / 8) / 8.0F - 0.5F) / 64.0F;
            float alpha = (255 / (j + 1)) / 255.0F;
            for (int k = 0; k < 6; k++) {
                float[] m = faceMatrices[k];
                for (float[] corner : corners) {
                    float x = corner[0];
                    float y = corner[1];
                    // The corner (x, y, 1, 1) through the face rotation.
                    out[at++] = m[0] * x + m[4] * y + m[8] + m[12];
                    out[at++] = m[1] * x + m[5] * y + m[9] + m[13];
                    out[at++] = m[2] * x + m[6] * y + m[10] + m[14];
                    out[at++] = 1;
                    out[at++] = dx;
                    out[at++] = dy;
                    out[at++] = 0;
                    out[at++] = 0;
                    out[at++] = corner[2];
                    out[at++] = corner[3];
                    out[at++] = alpha;
                    out[at++] = k;
                }
            }
        }
        // rotateAndBlurSkybox: GUI corners (normalised, y down) to vanilla's rotated uvs.
        float[][] blurCorners = { { 1, 1, 0, 1 }, { 1, 0, 1, 1 }, { 0, 0, 1, 0 }, { 0, 1, 0, 0 } };
        for (int j = 0; j < BLUR_QUADS; j++) {
            float alpha = 1.0F / (j + 1);
            float du = (j - 1) / 256.0F;
            for (float[] corner : blurCorners) {
                // GUI ortho to NDC (y up), then the GL-orientation flip.
                out[at++] = 2.0F * corner[0] - 1.0F;
                out[at++] = -(1.0F - 2.0F * corner[1]);
                out[at++] = 0.5F;
                out[at++] = 1;
                out[at++] = 0;
                out[at++] = 0;
                out[at++] = 0;
                out[at++] = 1;
                out[at++] = corner[2] + du;
                out[at++] = corner[3];
                out[at++] = alpha;
                out[at++] = 0;
            }
        }
        return out;
    }

    /** Whether six faces are loaded. */
    public boolean hasFaces() {
        return !facesGroup.equals(MemorySegment.NULL);
    }

    /** Uploads the six faces ({@code 0xAARRGGBB} rows, top first). Faces of a
     * different size than the first are resampled to it (nearest, like the
     * face sampler); oversized faces resample under {@link #FACE_CAP}. */
    public void setFaces(int[][] argb, int[] widths, int[] heights) {
        dropFaces();
        int width = Math.min(widths[0], FACE_CAP);
        int height = Math.min(heights[0], FACE_CAP);
        faces = GpuBuild.texture(device, width, height, 6, FORMAT,
                Wgpu.TEXTURE_USAGE_TEXTURE_BINDING | Wgpu.TEXTURE_USAGE_COPY_DST, "panorama faces");
        try (Arena scratch = Arena.ofConfined()) {
            long rowBytes = width * 4L;
            MemorySegment data = scratch.allocate(rowBytes * height, 4);
            MemorySegment destination = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(destination, faces);
            WGPUTexelCopyTextureInfo.aspect(destination, WebGPU.WGPUTextureAspect_All());
            MemorySegment rows = scratch.allocate(WGPUTexelCopyBufferLayout.layout()).fill((byte) 0);
            WGPUTexelCopyBufferLayout.bytesPerRow(rows, (int) rowBytes);
            WGPUTexelCopyBufferLayout.rowsPerImage(rows, height);
            MemorySegment extent = scratch.allocate(WGPUExtent3D.layout()).fill((byte) 0);
            WGPUExtent3D.width(extent, width);
            WGPUExtent3D.height(extent, height);
            WGPUExtent3D.depthOrArrayLayers(extent, 1);
            for (int layer = 0; layer < 6; layer++) {
                int[] source = argb[layer];
                int sw = widths[layer];
                int sh = heights[layer];
                for (int y = 0; y < height; y++) {
                    int sy = (int) ((long) y * sh / height);
                    for (int x = 0; x < width; x++) {
                        int c = source[sy * sw + (int) ((long) x * sw / width)];
                        // 0xAARRGGBB to little-endian RGBA bytes.
                        data.set(ValueLayout.JAVA_INT, (y * (long) width + x) * 4,
                                (c & 0xFF00FF00) | (c >>> 16 & 0xFF) | (c & 0xFF) << 16);
                    }
                }
                WGPUOrigin3D.z(WGPUTexelCopyTextureInfo.origin(destination), layer);
                WebGPU.wgpuQueueWriteTexture(queue, destination, data, rowBytes * height, rows, extent);
            }
            MemorySegment viewDescriptor = scratch.allocate(WGPUTextureViewDescriptor.layout()).fill((byte) 0);
            WGPUTextureViewDescriptor.dimension(viewDescriptor, WebGPU.WGPUTextureViewDimension_2DArray());
            WGPUTextureViewDescriptor.format(viewDescriptor, FORMAT);
            WGPUTextureViewDescriptor.mipLevelCount(viewDescriptor, 1);
            WGPUTextureViewDescriptor.arrayLayerCount(viewDescriptor, 6);
            facesView = Wgpu.require(WebGPU.wgpuTextureCreateView(faces, viewDescriptor), "panorama faces view");
            // Bindings 2 and 3 of the face layout.
            long stride = com.rustvulkan.wgpu.WGPUBindGroupEntry.layout().byteSize();
            MemorySegment entries = scratch.allocate(stride * 2).fill((byte) 0);
            MemorySegment textureEntry = entries.asSlice(0, com.rustvulkan.wgpu.WGPUBindGroupEntry.layout());
            com.rustvulkan.wgpu.WGPUBindGroupEntry.binding(textureEntry, 2);
            com.rustvulkan.wgpu.WGPUBindGroupEntry.textureView(textureEntry, facesView);
            MemorySegment samplerEntry = entries.asSlice(stride, com.rustvulkan.wgpu.WGPUBindGroupEntry.layout());
            com.rustvulkan.wgpu.WGPUBindGroupEntry.binding(samplerEntry, 3);
            com.rustvulkan.wgpu.WGPUBindGroupEntry.sampler(samplerEntry, nearest);
            MemorySegment descriptor = scratch.allocate(com.rustvulkan.wgpu.WGPUBindGroupDescriptor.layout())
                    .fill((byte) 0);
            com.rustvulkan.wgpu.WGPUBindGroupDescriptor.layout(descriptor, faceLayout);
            com.rustvulkan.wgpu.WGPUBindGroupDescriptor.entryCount(descriptor, 2);
            com.rustvulkan.wgpu.WGPUBindGroupDescriptor.entries(descriptor, entries);
            facesGroup = Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "panorama faces group");
        }
        rendered = Float.NaN;
    }

    /** Forgets the faces (resource reload); {@link #hasFaces} turns false. */
    public void dropFaces() {
        if (!facesGroup.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(facesGroup);
            facesGroup = MemorySegment.NULL;
        }
        if (!facesView.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureViewRelease(facesView);
            facesView = MemorySegment.NULL;
        }
        if (!faces.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureRelease(faces);
            faces = MemorySegment.NULL;
        }
        rendered = Float.NaN;
    }

    /** Encodes the cube and blur passes and this frame's uniforms. The
     * offscreen passes are skipped while the timer has not moved since the
     * last render: the copy still holds that panorama. */
    public void render(MemorySegment encoder, float timer, float guiWidth, float guiHeight) {
        if (!hasFaces()) {
            return;
        }
        float[] base = mul(rotate(180, 1, 0, 0), rotate(90, 0, 0, 1));
        float[] projection = mul(mul(targetClip(), perspective(120, 1, 0.05F, 10)), base);
        float pitch = (float) Math.sin(timer / 400.0F) * 25.0F + 20.0F;
        float[] rotation = mul(rotate(pitch, 1, 0, 0), rotate(-timer * 0.1F, 0, 1, 0));
        MemorySegment.copy(projection, 0, staging, ValueLayout.JAVA_FLOAT, 0, 16);
        MemorySegment.copy(rotation, 0, staging, ValueLayout.JAVA_FLOAT, 64, 16);
        float f = 120.0F / Math.max(guiWidth, guiHeight);
        staging.set(ValueLayout.JAVA_FLOAT, 128, guiHeight * f / 256.0F);
        staging.set(ValueLayout.JAVA_FLOAT, 132, guiWidth * f / 256.0F);
        staging.set(ValueLayout.JAVA_FLOAT, 136, 0);
        staging.set(ValueLayout.JAVA_FLOAT, 140, 0);
        WebGPU.wgpuQueueWriteBuffer(queue, uniforms, 0, staging, 144);
        if (timer == rendered) {
            return;
        }
        rendered = timer;
        MemorySegment pass = GpuBuild.colorPass(encoder, targetView, true);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, group0, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, facesGroup, 0, MemorySegment.NULL);
        // Pass-major geometry keeps vanilla's pass order: the first pass (all
        // six faces) writes alpha, the other 63 only colour.
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, cubeFirst);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 6 * 6, 1, 0, 0);
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, cubeRest);
        WebGPU.wgpuRenderPassEncoderDraw(pass, (CUBE_QUADS - 6) * 6, 1, 6 * 6, 0);
        GpuBuild.endPass(pass);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment source = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(source, target);
            WGPUTexelCopyTextureInfo.aspect(source, WebGPU.WGPUTextureAspect_All());
            MemorySegment destination = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(destination, copy);
            WGPUTexelCopyTextureInfo.aspect(destination, WebGPU.WGPUTextureAspect_All());
            MemorySegment extent = scratch.allocate(WGPUExtent3D.layout()).fill((byte) 0);
            WGPUExtent3D.width(extent, SIZE);
            WGPUExtent3D.height(extent, SIZE);
            WGPUExtent3D.depthOrArrayLayers(extent, 1);
            for (int i = 0; i < 7; i++) {
                WebGPU.wgpuCommandEncoderCopyTextureToTexture(encoder, source, destination, extent);
                if (i == 6) {
                    break;
                }
                pass = GpuBuild.colorPass(encoder, targetView, false);
                WebGPU.wgpuRenderPassEncoderSetPipeline(pass, blur);
                WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, group0, 0, MemorySegment.NULL);
                WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, copyGroup, 0, MemorySegment.NULL);
                WebGPU.wgpuRenderPassEncoderDraw(pass, BLUR_QUADS * 6, 1, CUBE_QUADS * 6, 0);
                GpuBuild.endPass(pass);
            }
        }
    }

    /** The final full-screen quad, into the frame's main pass (which has the
     * depth attachment; the quad neither tests nor writes it). */
    public void draw(MemorySegment pass) {
        if (!hasFaces() || Float.isNaN(rendered)) {
            return;
        }
        WebGPU.wgpuRenderPassEncoderSetPipeline(pass, finalQuad);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 0, group0, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderSetBindGroup(pass, 1, copyGroup, 0, MemorySegment.NULL);
        WebGPU.wgpuRenderPassEncoderDraw(pass, 6, 1, 0, 0);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        dropFaces();
        WebGPU.wgpuBindGroupRelease(copyGroup);
        WebGPU.wgpuBindGroupRelease(group0);
        WebGPU.wgpuBufferRelease(vertices);
        WebGPU.wgpuBufferRelease(uniforms);
        WebGPU.wgpuSamplerRelease(linear);
        WebGPU.wgpuSamplerRelease(nearest);
        WebGPU.wgpuTextureViewRelease(copyView);
        WebGPU.wgpuTextureRelease(copy);
        WebGPU.wgpuTextureViewRelease(targetView);
        WebGPU.wgpuTextureRelease(target);
        WebGPU.wgpuRenderPipelineRelease(finalQuad);
        WebGPU.wgpuRenderPipelineRelease(blur);
        WebGPU.wgpuRenderPipelineRelease(cubeRest);
        WebGPU.wgpuRenderPipelineRelease(cubeFirst);
        WebGPU.wgpuPipelineLayoutRelease(facePipelineLayout);
        WebGPU.wgpuPipelineLayoutRelease(copyPipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(faceLayout);
        WebGPU.wgpuBindGroupLayoutRelease(copyLayout);
        WebGPU.wgpuBindGroupLayoutRelease(layout0);
        WebGPU.wgpuShaderModuleRelease(shader);
        stagingArena.close();
    }
}
