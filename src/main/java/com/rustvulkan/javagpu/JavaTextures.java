/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.EntityTextures;
import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUOrigin3D;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferLayout;
import com.rustvulkan.wgpu.WGPUTexelCopyTextureInfo;
import com.rustvulkan.wgpu.WGPUTextureDescriptor;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * GL-texture → wgpu texture cache for the Java renderer. Pixels come from the
 * same readback the Rust capture uses ({@link EntityTextures#readBoundLevel0}) —
 * in GL-less mode the stub serves them from memory. Capture happens at emission
 * time while the texture is still bound, never later.
 *
 * <p>Invalidation mirrors the Rust cache: the GlStateManager upload/delete
 * hooks funnel through {@link EntityTextures}, which calls {@link #invalidate}
 * here, so both backends age out together.
 */
public final class JavaTextures {
    private static final int MAX_SIDE = 4096;

    private static MemorySegment device;
    private static MemorySegment queue;
    private static Arena arena;
    private static TexturedRectPipeline pipeline;
    private static ItemPipeline itemPipeline;
    private static MeshPipeline meshPipeline;
    private static TerrainPipeline terrainPipeline;
    private static SkyPipeline skyPipeline;

    private static CloudPipeline cloudPipeline;
    private static EntityPipeline entityPipeline;
    private static ParticlePipeline particlePipeline;

    public static void attachClouds(CloudPipeline clouds) {
        cloudPipeline = clouds;
    }

    public static void attachSky(SkyPipeline sky) {
        skyPipeline = sky;
    }

    private static final class Entry {
        MemorySegment texture;
        MemorySegment view;
        int sampler = 1 << 2 | 1 << 4;
        int width;
        int height;
        int levels = 1;
        boolean samplerDirty;
    }

    // Primitive-keyed: these are looked up several times per draw, and an
    // Integer key was boxed on every lookup.
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Entry> ENTRIES =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    // --- Uploads at the source -------------------------------------------
    // The game's own texture uploads (glTexImage2D / glTexSubImage2D through
    // GlStateManager, in vanilla's BGRA int format) go straight to the wgpu
    // texture. Without this a texture was read back out of the GL layer the
    // first time a draw used it (a hitch on the first open of a screen), and
    // every later glTexSubImage2D threw the wgpu copy and its bind groups
    // away for a full re-read. Uploads in any other form keep that path.

    /** Textures allocated with no pixels (vanilla allocates, then fills with
     * glTexSubImage2D): glId to width << 32 | height. */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Long> BLANK =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    private static boolean mipUpload;

    /** {@code TextureUtil.uploadTextureMipmap} is running: its hook already
     * wrote every level of the region. */
    public static void mipUpload(boolean running) {
        mipUpload = running;
    }

    /** {@code glTexImage2D} for level 0 returned, after the old copy was
     * invalidated. */
    public static void allocated(int glId, int width, int height, int format, int type,
            java.nio.IntBuffer pixels) {
        if (device == null || glId <= 0 || width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) {
            return;
        }
        if (pixels == null) {
            BLANK.put(glId, Long.valueOf((long) width << 32 | height));
        } else if (vanillaFormat(format, type) && pixels.remaining() >= width * height && plainUnpack()) {
            Entry entry = upload(glId, width, height, rgba(pixels, width * height), 1);
            if (entry != null) {
                entry.samplerDirty = true;
                ENTRIES.put(glId, entry);
            }
        }
    }

    /** {@code glTexSubImage2D} for level 0 of the bound texture. True when the
     * wgpu copy is current afterwards, so nothing needs invalidating. */
    public static boolean subImage(int glId, int x, int y, int width, int height, int format, int type,
            java.nio.IntBuffer pixels) {
        if (device == null || glId <= 0) {
            return false;
        }
        Entry entry = ENTRIES.get(glId);
        if (entry != null && mipUpload) {
            return true;
        }
        if (entry != null && entry.levels > 1 || width <= 0 || height <= 0 || pixels == null
                || !vanillaFormat(format, type) || pixels.remaining() < width * height || !plainUnpack()) {
            return false;
        }
        if (entry == null) {
            Long size = BLANK.remove(glId);
            if (size == null) {
                // Content this class never saw: the first use reads it back.
                return false;
            }
            entry = upload(glId, (int) (size >>> 32), (int) (long) size, null, 1);
            if (entry == null) {
                return false;
            }
            // The sampler state is read when a draw first uses the texture.
            entry.samplerDirty = true;
            ENTRIES.put(glId, entry);
        }
        if (x < 0 || y < 0 || x + width > entry.width || y + height > entry.height) {
            return false;
        }
        writeLevel(entry, 0, width, height, rgba(pixels, width * height), x, y);
        return true;
    }

    private static boolean vanillaFormat(int format, int type) {
        return format == 0x80E1 /* GL_BGRA */ && type == 0x8367 /* GL_UNSIGNED_INT_8_8_8_8_REV */;
    }

    /** No pixel-unpack state that would make the client buffer mean something
     * other than tightly packed rows. */
    private static boolean plainUnpack() {
        return GL11.glGetInteger(0x0CF2 /* GL_UNPACK_ROW_LENGTH */) == 0
                && GL11.glGetInteger(0x0CF3 /* GL_UNPACK_SKIP_ROWS */) == 0
                && GL11.glGetInteger(0x0CF4 /* GL_UNPACK_SKIP_PIXELS */) == 0
                && GL11.glGetInteger(0x88EF /* GL_PIXEL_UNPACK_BUFFER_BINDING */) == 0;
    }

    /** ARGB ints (from the buffer's position) as RGBA bytes. */
    private static ByteBuffer rgba(java.nio.IntBuffer argb, int count) {
        ByteBuffer out = ByteBuffer.allocateDirect(count * 4);
        int from = argb.position();
        for (int i = 0; i < count; i++) {
            int c = argb.get(from + i);
            out.put(i * 4, (byte) (c >> 16)).put(i * 4 + 1, (byte) (c >> 8)).put(i * 4 + 2, (byte) c)
                    .put(i * 4 + 3, (byte) (c >>> 24));
        }
        return out;
    }

    /** Vanilla's own mip levels 1+ per GL texture (ARGB ints, full level size),
     * recorded from {@code TextureUtil.uploadTextureMipmap}: per-sprite,
     * gamma-correct blending that a box filter over the composed atlas can't
     * reproduce. */
    private static final class MipStore {
        final int baseWidth;
        final int baseHeight;
        final int[][] levels = new int[16][];

        MipStore(int baseWidth, int baseHeight) {
            this.baseWidth = baseWidth;
            this.baseHeight = baseHeight;
        }
    }

    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<MipStore> MIPS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    /** One sprite region of mip {@code level} uploaded to {@code glId}. Client thread. */
    public static void mipLevel(int glId, int level, int[] data, int width, int height, int x, int y) {
        if (glId <= 0 || level <= 0 || level >= 16 || data == null || width <= 0 || height <= 0) {
            return;
        }
        int baseWidth = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0,
                org.lwjgl.opengl.GL11.GL_TEXTURE_WIDTH);
        int baseHeight = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0,
                org.lwjgl.opengl.GL11.GL_TEXTURE_HEIGHT);
        if (baseWidth <= 0 || baseHeight <= 0) {
            return;
        }
        MipStore store = MIPS.get(glId);
        if (store == null || store.baseWidth != baseWidth || store.baseHeight != baseHeight) {
            store = new MipStore(baseWidth, baseHeight);
            MIPS.put(glId, store);
        }
        int lw = Math.max(1, baseWidth >> level);
        int lh = Math.max(1, baseHeight >> level);
        int[] target = store.levels[level];
        if (target == null) {
            target = store.levels[level] = new int[lw * lh];
        }
        int rows = Math.min(height, lh - y);
        int cols = Math.min(width, lw - x);
        if (x < 0 || y < 0 || rows <= 0 || cols <= 0 || data.length < width * height) {
            return;
        }
        for (int row = 0; row < rows; row++) {
            System.arraycopy(data, row * width, target, (y + row) * lw + x, cols);
        }
    }

    /** The GL texture was deleted: its recorded mip levels are gone too. */
    public static void dropMips(int glId) {
        MIPS.remove(glId);
    }

    private static ByteBuffer recordedLevel(int glId, Entry entry, int level, int w, int h) {
        MipStore store = MIPS.get(glId);
        if (store == null || store.baseWidth != entry.width || store.baseHeight != entry.height
                || store.levels[level] == null || store.levels[level].length != w * h) {
            return null;
        }
        int[] argb = store.levels[level];
        ByteBuffer out = ByteBuffer.allocateDirect(w * h * 4);
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            out.put(i * 4, (byte) (c >> 16)).put(i * 4 + 1, (byte) (c >> 8)).put(i * 4 + 2, (byte) c)
                    .put(i * 4 + 3, (byte) (c >>> 24));
        }
        return out;
    }

    private JavaTextures() {
    }

    public static void attach(MemorySegment dev, MemorySegment q, Arena a, TexturedRectPipeline owner) {
        device = dev;
        queue = q;
        arena = a;
        pipeline = owner;
    }

    /** The item pipeline shares the texture objects and keeps its own bind
     * groups (they are layout-specific); registered here so invalidation can
     * drop its cache too. */
    public static void attachItems(ItemPipeline items) {
        itemPipeline = items;
    }

    /** Terrain keeps one atlas/lightmap bind group; registered so any
     * invalidation forces it to be rebuilt. */
    public static void attachTerrain(TerrainPipeline terrain) {
        terrainPipeline = terrain;
    }

    /** Same registration for the residual mesh pipeline. */
    public static void attachMeshes(MeshPipeline meshes) {
        meshPipeline = meshes;
    }

    private static MeshPipeline worldMeshPipeline;

    /** Same registration for the world mesh floor's pipeline. */
    public static void attachWorldMeshes(MeshPipeline meshes) {
        worldMeshPipeline = meshes;
    }

    /** Same registration for the world-space entity pipeline. */
    public static void attachEntities(EntityPipeline entities) {
        entityPipeline = entities;
    }

    /** Same registration for the particle pipeline. Additional particle-layout
     * pipelines (the crack overlay variant) register through the same hook. */
    public static void attachParticles(ParticlePipeline particles) {
        if (particlePipeline == null) {
            particlePipeline = particles;
        } else {
            extraParticles.add(particles);
        }
    }

    private static final java.util.List<ParticlePipeline> extraParticles = new java.util.ArrayList<>();

    public static void detach() {
        if (terrainPipeline != null) {
            terrainPipeline.forgetTextures();
        }
        for (Entry entry : ENTRIES.values()) {
            WebGPU.wgpuTextureViewRelease(entry.view);
            WebGPU.wgpuTextureDestroy(entry.texture);
            WebGPU.wgpuTextureRelease(entry.texture);
        }
        ENTRIES.clear();
        device = null;
        queue = null;
        pipeline = null;
    }

    /** Captures the glId's pixels if they aren't cached yet. Must be called at
     * emission time, while the texture is still bound — the readback answers
     * the current binding, so a lazy capture at draw time would read whatever
     * texture the game happened to leave bound. The wgpu upload is a queue
     * write: it orders before the frame's not-yet-submitted command buffer,
     * so same-frame use is correct. */
    public static void captureAtEmission(int glId, int unit) {
        Entry known = ENTRIES.get(glId);
        if (known != null && !known.samplerDirty) {
            return;
        }
        int active = com.rustvulkan.gl.GlState.activeUnit();
        if (active == unit) {
            captureAtEmission(glId);
            return;
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        try {
            captureAtEmission(glId);
        } finally {
            GL13.glActiveTexture(active);
        }
    }

    public static void captureAtEmission(int glId) {
        captureBound(glId, 1);
    }

    /** Captures {@code glId} when the emitter can't guarantee it is still
     * bound (entity poses flush at scope end, after the renderer has moved on):
     * binds it, captures, restores. In GL-less mode the stub owns the binding
     * state, so this costs nothing but mirror updates. */
    public static void captureRebinding(int glId, int unit) {
        if (glId <= 0) {
            return;
        }
        Entry known = ENTRIES.get(glId);
        if (known != null && !known.samplerDirty) {
            return;
        }
        int active = com.rustvulkan.gl.GlState.activeUnit();
        int previous = com.rustvulkan.gl.GlState.boundTexture(unit);
        boolean switchUnit = active != unit;
        if (switchUnit) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glId);
        try {
            captureAtEmission(glId);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
            if (switchUnit) {
                GL13.glActiveTexture(active);
            }
        }
    }

    /** Like {@link #captureAtEmission(int, int)} with a full mip chain generated in
     * Java ({@code levels} including the base): the GL-less stub stores only level 0,
     * so the chain vanilla uploaded is not readable — rebuild it with an alpha-weighted
     * 2x2 box filter. */
    public static void captureMipmapped(int glId, int unit, int levels) {
        Entry known = ENTRIES.get(glId);
        // An earlier single-level capture of the same texture (GUI items sample
        // the blocks atlas too) must not stand in for the mip chain.
        if (known != null && !known.samplerDirty && known.levels >= Math.min(levels,
                32 - Integer.numberOfLeadingZeros(Math.max(1, Math.min(known.width, known.height))))) {
            return;
        }
        if (known != null) {
            invalidate(glId);
        }
        int active = com.rustvulkan.gl.GlState.activeUnit();
        if (active != unit) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        }
        try {
            captureBound(glId, levels);
        } finally {
            if (active != unit) {
                GL13.glActiveTexture(active);
            }
        }
    }

    private static void captureBound(int glId, int levels) {
        if (device == null || glId == 0) {
            return;
        }
        Entry known = ENTRIES.get(glId);
        if (known != null) {
            if (known.samplerDirty) {
                known.samplerDirty = false;
                int flags = queryBoundSampler();
                if (flags != known.sampler) {
                    known.sampler = flags;
                    if (worldMeshPipeline != null) {
                        worldMeshPipeline.forget(glId);
                    }
                    if (meshPipeline != null) {
                        meshPipeline.forget(glId);
                    }
                }
            }
            return;
        }
        int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) {
            return;
        }
        long began = System.nanoTime();
        ByteBuffer pixels = EntityTextures.readBoundLevel0(width, height);
        int maxLevels = 32 - Integer.numberOfLeadingZeros(Math.min(width, height));
        Entry entry = upload(glId, width, height, pixels, Math.max(1, Math.min(levels, maxLevels)));
        Warmup.textureCaptured(System.nanoTime() - began);
        if (entry != null) {
            entry.sampler = queryBoundSampler();
            ENTRIES.put(glId, entry);
        }
    }

    /** The bound texture's GL sampler state in {@link EntityTextures#samplerFlags}
     * bits (0 min linear, 1 mag linear, 2-3 wrap S, 4-5 wrap T). */
    private static int queryBoundSampler() {
        return EntityTextures.samplerFlags(
                GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER),
                GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER),
                GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S),
                GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T)) & 0x3f;
    }

    /** A sampler parameter of this texture changed: re-query it on its next emission. */
    public static void samplerChanged(int glId) {
        Entry entry = ENTRIES.get(glId);
        if (entry != null) {
            entry.samplerDirty = true;
        }
    }

    /** Captured sampler bits for the glId; nearest/clamp for the white fallback. */
    public static int samplerFlags(int glId) {
        Entry entry = ENTRIES.get(glId);
        return entry == null ? (1 << 2 | 1 << 4) : entry.sampler;
    }

    /** The glId's cached texture view for a pipeline's {@code bindGroupFor} —
     * a pure lookup at draw time; capture belongs to emission. glId 0 is the
     * fixed-function "no texture" binding: a lazily created 1×1 white, so
     * untextured draws sample 1.0 and modulate to their vertex color exactly
     * like the fixed-function pipeline. */
    public static MemorySegment viewFor(int glId) {
        if (glId == 0) {
            return whiteView();
        }
        Entry entry = ENTRIES.get(glId);
        return entry == null ? MemorySegment.NULL : entry.view;
    }

    private static MemorySegment whiteView;

    private static MemorySegment whiteView() {
        if (whiteView == null && device != null) {
            ByteBuffer pixel = ByteBuffer.allocateDirect(4);
            pixel.put(new byte[] { (byte) 255, (byte) 255, (byte) 255, (byte) 255 });
            pixel.flip();
            Entry entry = upload(0, 1, 1, pixel);
            whiteView = entry == null ? MemorySegment.NULL : entry.view;
        }
        return whiteView == null ? MemorySegment.NULL : whiteView;
    }

    private static Entry upload(int glId, int width, int height, ByteBuffer pixels) {
        return upload(glId, width, height, pixels, 1);
    }

    private static Entry upload(int glId, int width, int height, ByteBuffer pixels, int levels) {
        Entry entry = new Entry();
        MemorySegment extent = arena.allocate(WGPUExtent3D.layout()).fill((byte) 0);
        WGPUExtent3D.width(extent, width);
        WGPUExtent3D.height(extent, height);
        WGPUExtent3D.depthOrArrayLayers(extent, 1);
        MemorySegment descriptor = arena.allocate(WGPUTextureDescriptor.layout()).fill((byte) 0);
        WGPUTextureDescriptor.usage(descriptor, Wgpu.TEXTURE_USAGE_COPY_DST | Wgpu.TEXTURE_USAGE_TEXTURE_BINDING);
        WGPUTextureDescriptor.dimension(descriptor, WebGPU.WGPUTextureDimension_2D());
        WGPUTextureDescriptor.size(descriptor, extent);
        WGPUTextureDescriptor.format(descriptor, WebGPU.WGPUTextureFormat_RGBA8Unorm());
        WGPUTextureDescriptor.mipLevelCount(descriptor, levels);
        WGPUTextureDescriptor.sampleCount(descriptor, 1);
        entry.texture = Wgpu.require(WebGPU.wgpuDeviceCreateTexture(device, descriptor), "gui texture");
        if (entry.texture.equals(MemorySegment.NULL)) {
            return null;
        }
        // NULL view descriptor: a zeroed struct means literally zero mip
        // levels in wgpu-native and panics fatally — NULL asks for the default.
        entry.view = Wgpu.require(WebGPU.wgpuTextureCreateView(entry.texture, MemorySegment.NULL), "gui texture view");
        entry.width = width;
        entry.height = height;
        entry.levels = levels;
        if (pixels != null) {
            write(glId, entry, pixels);
        }
        return entry;
    }

    /** Java-owned pixels under a synthetic key (no GL readback): rewrites the texture in
     * place when the size matches, so views and bind groups stay valid. */
    public static void putPixels(int key, int width, int height, ByteBuffer rgba) {
        if (device == null) {
            return;
        }
        Entry entry = ENTRIES.get(key);
        if (entry != null && entry.width == width && entry.height == height) {
            write(key, entry, rgba);
            return;
        }
        invalidate(key);
        entry = upload(key, width, height, rgba);
        if (entry != null) {
            ENTRIES.put(key, entry);
        }
    }

    private static void write(int glId, Entry entry, ByteBuffer pixels) {
        writeLevel(entry, 0, entry.width, entry.height, pixels);
        ByteBuffer level = pixels;
        int w = entry.width;
        int h = entry.height;
        for (int i = 1; i < entry.levels; i++) {
            ByteBuffer previous = level;
            int pw = w;
            int ph = h;
            w = Math.max(1, w >> 1);
            h = Math.max(1, h >> 1);
            // Vanilla's recorded level when it has one; otherwise a box filter.
            level = recordedLevel(glId, entry, i, w, h);
            if (level == null) {
                level = downsample(previous, pw, ph);
            }
            writeLevel(entry, i, w, h, level);
        }
    }

    /** One mip step, RGBA8: colour averaged weighted by alpha (so transparent
     * texels don't darken cutout edges), alpha averaged plainly. */
    private static ByteBuffer downsample(ByteBuffer src, int w, int h) {
        int nw = Math.max(1, w >> 1);
        int nh = Math.max(1, h >> 1);
        ByteBuffer dst = ByteBuffer.allocateDirect(nw * nh * 4);
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                int r = 0, g = 0, b = 0, a = 0, rr = 0, gg = 0, bb = 0;
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        int sx = Math.min(w - 1, x * 2 + dx);
                        int sy = Math.min(h - 1, y * 2 + dy);
                        int p = (sy * w + sx) * 4;
                        int pa = src.get(p + 3) & 0xff;
                        r += (src.get(p) & 0xff) * pa;
                        g += (src.get(p + 1) & 0xff) * pa;
                        b += (src.get(p + 2) & 0xff) * pa;
                        rr += src.get(p) & 0xff;
                        gg += src.get(p + 1) & 0xff;
                        bb += src.get(p + 2) & 0xff;
                        a += pa;
                    }
                }
                int q = (y * nw + x) * 4;
                if (a > 0) {
                    dst.put(q, (byte) (r / a)).put(q + 1, (byte) (g / a)).put(q + 2, (byte) (b / a));
                } else {
                    dst.put(q, (byte) (rr / 4)).put(q + 1, (byte) (gg / 4)).put(q + 2, (byte) (bb / 4));
                }
                dst.put(q + 3, (byte) (a / 4));
            }
        }
        return dst;
    }

    /** One sprite rectangle of a captured texture, straight from vanilla's
     * {@code uploadTextureMipmap} data (ARGB ints) — animation frames land here
     * per mip level, keeping the wgpu copy current without re-readback. No-op
     * when the texture isn't captured yet: the first capture reads the final
     * pixels. Returns without writing when the region escapes the level. */
    public static void writeRegion(int glId, int level, int[] argb, int width, int height, int x, int y) {
        if (device == null || argb == null || width <= 0 || height <= 0 || argb.length < width * height) {
            return;
        }
        Entry entry = ENTRIES.get(glId);
        if (entry == null || level < 0 || level >= entry.levels) {
            return;
        }
        int lw = Math.max(1, entry.width >> level);
        int lh = Math.max(1, entry.height >> level);
        if (x < 0 || y < 0 || x + width > lw || y + height > lh) {
            return;
        }
        ByteBuffer rgba = ByteBuffer.allocateDirect(width * height * 4);
        for (int i = 0; i < width * height; i++) {
            int c = argb[i];
            rgba.put(i * 4, (byte) (c >> 16)).put(i * 4 + 1, (byte) (c >> 8)).put(i * 4 + 2, (byte) c)
                    .put(i * 4 + 3, (byte) (c >>> 24));
        }
        writeLevel(entry, level, width, height, rgba, x, y);
    }

    private static void writeLevel(Entry entry, int mipLevel, int width, int height, ByteBuffer pixels) {
        writeLevel(entry, mipLevel, width, height, pixels, 0, 0);
    }

    private static void writeLevel(Entry entry, int mipLevel, int width, int height, ByteBuffer pixels,
            int originX, int originY) {

        // The upload pads rows to wgpu's 256-byte alignment, same dance as the
        // font pages. Staging is transient: the shared arena never frees, so
        // per-upload scratch keeps repeated re-uploads from leaking.
        int stride = width * 4;
        int paddedStride = (stride + 255) & ~255;
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment data = scratch.allocate((long) paddedStride * height);
            MemorySegment source = MemorySegment.ofBuffer(pixels);
            for (int row = 0; row < height; row++) {
                MemorySegment.copy(source, (long) row * stride, data,
                        (long) row * paddedStride, stride);
            }
            MemorySegment destination = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(destination, entry.texture);
            WGPUTexelCopyTextureInfo.mipLevel(destination, mipLevel);
            WGPUTexelCopyTextureInfo.aspect(destination, WebGPU.WGPUTextureAspect_All());
            MemorySegment origin = scratch.allocate(WGPUOrigin3D.layout()).fill((byte) 0);
            WGPUOrigin3D.x(origin, originX);
            WGPUOrigin3D.y(origin, originY);
            WGPUTexelCopyTextureInfo.origin(destination, origin);
            MemorySegment dataLayout = scratch.allocate(WGPUTexelCopyBufferLayout.layout()).fill((byte) 0);
            WGPUTexelCopyBufferLayout.offset(dataLayout, 0);
            WGPUTexelCopyBufferLayout.bytesPerRow(dataLayout, paddedStride);
            WGPUTexelCopyBufferLayout.rowsPerImage(dataLayout, height);
            MemorySegment writeExtent = scratch.allocate(WGPUExtent3D.layout()).fill((byte) 0);
            WGPUExtent3D.width(writeExtent, width);
            WGPUExtent3D.height(writeExtent, height);
            WGPUExtent3D.depthOrArrayLayers(writeExtent, 1);
            WebGPU.wgpuQueueWriteTexture(queue, destination, data, (long) paddedStride * height,
                    dataLayout, writeExtent);
        }
    }

    /** The texture's pixels changed or it was deleted: drop the cached copy so
     * the next use re-captures. Called from {@link EntityTextures}' invalidation
     * paths, which the GL hooks already funnel through. */
    public static void invalidate(int glId) {
        com.rustvulkan.JavaText.textureInvalidated(glId);
        BLANK.remove(glId);
        Entry entry = ENTRIES.remove(glId);
        if (entry == null || pipeline == null) {
            return;
        }
        pipeline.forget(glId);
        if (itemPipeline != null) {
            itemPipeline.forget(glId);
        }
        if (worldMeshPipeline != null) {
            worldMeshPipeline.forget(glId);
        }
        if (meshPipeline != null) {
            meshPipeline.forget(glId);
        }
        if (terrainPipeline != null) {
            terrainPipeline.forgetTextures();
        }
        if (skyPipeline != null) {
            skyPipeline.forgetTextures();
        }
        if (cloudPipeline != null) {
            cloudPipeline.forgetTextures();
        }
        if (entityPipeline != null) {
            entityPipeline.invalidate(glId);
        }
        if (particlePipeline != null) {
            particlePipeline.invalidate(glId);
        }
        for (ParticlePipeline extra : extraParticles) {
            extra.invalidate(glId);
        }
        WebGPU.wgpuTextureViewRelease(entry.view);
        WebGPU.wgpuTextureDestroy(entry.texture);
        WebGPU.wgpuTextureRelease(entry.texture);
    }
}
