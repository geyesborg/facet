package com.rustvulkan;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;

import com.rustvulkan.mixin.SimpleTextureAccessor;
import com.rustvulkan.mixin.TextureManagerAccessor;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;
import com.rustvulkan.gl.GlStream;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBImaging;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

public final class EntityTextures {
    private static final int MAX_SIDE = 4096;
    private static final int CHUNK_BYTES = 1 << 20;
    /** Fill byte for mip regions before readback: the GL-less stub only
     * stores level 0, so a region that still reads as sentinel afterwards
     * means no data arrived and the chain ends there. */
    private static final byte MIP_SENTINEL = (byte) 0xA5;
    private static final int[] PACK_PARAMETERS = {
        GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS,
        GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST
    };
    private static final java.nio.FloatBuffer IMAGING_MATRIX = BufferUtils.createFloatBuffer(16);
    private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet SENT = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private static final Map<Integer, Integer> VERSIONS = new HashMap<>();
    /** Reverse of {@link #VERSIONS}: wire handle → the GL name it was captured
     * from. The in-process Java renderer keys textures by GL name; the wire
     * handles exist for the Rust side. Overwrites are fine: file-backed handles
     * decode to the same pixels from any of their GL names. */
    private static final Map<Integer, Integer> HANDLE_GL = new HashMap<>();
    private static final Map<Integer, Integer> SAMPLERS = new HashMap<>();
    private static final Map<Integer, Size> DIMENSIONS = new HashMap<>();
    /** Per wire handle: the captured texture has no alpha channel (TEXTURE_RGB flag). */
    private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet NO_ALPHA = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    /** GL texture name → asset path for file-backed textures Rust decodes
     * itself from the asset roots (tag 28), skipping the pixel readback. */
    private static final Map<Integer, String> RESOURCES = new HashMap<>();
    /** Asset-file textures by path: one handle per path for the whole session.
     * Rust decodes the file itself and keeps it across world resets; only a
     * resource reload retires these. */
    private static final Map<String, Integer> FILES = new HashMap<>();
    private static final Set<Integer> FILE_HANDLES = new HashSet<>();
    /** File records sent since the last reset. Re-sent once after a reset (a
     * ring recovery may have dropped them); Rust skips a path it already holds. */
    private static final Set<Integer> FILES_SENT = new HashSet<>();

    /** Level-0 dimensions + whether the storage is plain 8-bit RGBA (the only
     * format a raw RGBA byte patch can reproduce). */
    record Size(int width, int height, boolean rgba8) {
    }

    private static java.lang.reflect.Field rotatedField;
    private static boolean rotatedFieldResolved;

    /** Actual GL_UNPACK_* state at the sub-image call. */
    record Unpack(int rowLength, int skipRows, int skipPixels, int alignment, boolean swapBytes) {
    }
    private static final Set<Integer> RETIRED = new HashSet<>();
    private static final it.unimi.dsi.fastutil.ints.IntOpenHashSet FRAME_HANDLES = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    /** GL names whose atlas went out as a sprite-layout record: Rust animates
     * the composed atlas itself, so the per-tick `glTexSubImage2D` animation
     * updates are skipped on this side (they still execute on GL for
     * untracked consumers like FBO-bound mod draws). */
    private static final Set<Integer> LAYOUT_ATLASES = new HashSet<>();

    /** Whether this GL name shipped via the sprite-layout record — the marker
     * Rust needs to skip its per-tick animation uploads entirely
     * (`TextureMap.updateAnimations`). */
    public static boolean layoutAtlas(int glId) {
        forgetHits();
        return LAYOUT_ATLASES.contains(glId);
    }

    /** GL names that are FBO colour attachments: their draws are captured as an
     * FBO lane (`TAG_FBO_BEGIN`/`END`) and replayed on the GPU — the texture
     * handle IS the render target, so no pixel readback ever ships. */
    private static final Set<Integer> FBO_TEX = new HashSet<>();

    /** Registers {@code glId} (a non-main Framebuffer's colour attachment) as an
     * FBO render target and returns its texture handle — 0 when oversized, which
     * keeps the readback path for that texture. Emits the `TAG_FBO_TEXTURE`
     * declaration once per GL name; the per-bind lane records ride on it. */
    /** Level-0 dims once a texture has been sized, else null — raw-FBO lanes
     * resolve their attachment this way (the readback floor covers unknowns). */
    static Size textureSize(int glId) {
        return DIMENSIONS.get(glId);
    }

    static int fboTexture(int glId, int width, int height) {
        forgetHits();
        if (feed == null || width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) {
            return 0;
        }
        Integer handle = VERSIONS.get(glId);
        if (handle == null || handle == 0) {
            handle = reserve();
            VERSIONS.put(glId, handle);
        }
        if (FBO_TEX.add(glId)) {
            if (feed.headroom() < 16 + 64) {
                FBO_TEX.remove(glId); // retry on the next bind
                return 0;
            }
            feed.begin(FeedBuffer.TAG_FBO_TEXTURE, 16)
                    .putInt(handle).putInt(width).putInt(height);
            SENT.add(glId);
        }
        return handle;
    }

    /** Whether {@code glId} is a known FBO attachment — its content comes from a
     * Rust-side replay, never from pixels. */
    static boolean isFboTexture(int glId) {
        return FBO_TEX.contains(glId);
    }
    /** Reserved texture handle meaning "the frame's Rust-generated lightmap" in
     * stage records — `native::lightmap::TEXTURE_ID`. Handles count up from 1. */
    static final int LIGHTMAP_TEXTURE_ID = Integer.MAX_VALUE;
    /** Linear min+mag, clamp-to-edge on both axes — vanilla's `enableLightmap`
     * sampler params, in the tag-22 flag encoding. */
    static final int LIGHTMAP_SAMPLER = 1 | 2 | (1 << 2) | (1 << 4);
    private static int nextHandle = 1;
    private static FeedBuffer feed;
    private static ByteBuffer pixels;
    /** Bumped on every tracked texParameter/pixel-write call — memo keys for
     * sampler-state readers (TerrainSamplingCapture) that would otherwise re-query. */
    private static int paramVersion;

    static int paramVersion() {
        return paramVersion;
    }

    private EntityTextures() {
    }

    static void attach(FeedBuffer target) {
        feed = target;
    }

    static void reset() {
        forgetHits();
        SENT.clear();
        VERSIONS.clear();
        HANDLE_GL.clear();
        SAMPLERS.clear();
        DIMENSIONS.clear();
        NO_ALPHA.clear();
        RETIRED.clear();
        FRAME_HANDLES.clear();
        LAYOUT_ATLASES.clear();
        FBO_TEX.clear();
        FILES_SENT.clear();
        AtlasSprites.resetSent();
        // Resources outlive worlds: RESOURCES (GL name -> asset path) is kept in
        // step by the bind and delete hooks, and handles are never reused — a
        // reused handle let caches that span the reset point at another texture
        // (the font's handle became a mob skin's, dropping all GUI text).
        pixels = null;
        paramVersion++;
    }

    /** The GL name a wire handle was captured from, or 0 — the in-process
     * Java renderer's texture store keys by GL name. */
    public static int glForHandle(int handle) {
        Integer gl = HANDLE_GL.get(handle);
        return gl == null ? 0 : gl;
    }

    record Binding(int texture, int sampler) {
    }

    /** A file-backed GL name gets its path's session handle; anything else
     * keeps its own handle (never a file handle, whose image is immutable). */
    private static int handleFor(int glId, Integer existing) {
        scanResourceIndex();
        String path = RESOURCES.get(glId);
        if (path != null) {
            return fileHandle(path);
        }
        return existing != null && existing != 0 && !FILE_HANDLES.contains(existing) ? existing : reserve();
    }

    private static int fileHandle(String path) {
        Integer handle = FILES.get(path);
        if (handle == null) {
            handle = reserve();
            FILES.put(path, handle);
            FILE_HANDLES.add(handle);
        }
        return handle;
    }

    /** The handle for an asset file Rust loads itself (tag 28), sending its
     * record if this reset hasn't yet. */
    static int file(String path) {
        int handle = fileHandle(path);
        if (feed != null && FILES_SENT.add(handle)) {
            RustVulkanMod.ensureAssetFile(path);
            byte[] bytes = path.getBytes(StandardCharsets.UTF_8);
            feed.begin(FeedBuffer.TAG_RESOURCE_TEXTURE, 12L + bytes.length).putInt(handle).putString(bytes);
        }
        return handle;
    }

    private static void retire(int handle) {
        forgetHits();
        if (!FILE_HANDLES.contains(handle)) {
            RETIRED.add(handle);
        }
    }

    /** {@code TextureManager.onResourceManagerReload}: pack contents may have
     * changed, so every file handle retires and paths get fresh handles. */
    public static void resourcesReloaded() {
        forgetHits();
        // Cached entity-render windows name the pre-reload file handles; those
        // handles are retired below, so the renders must be collected again.
        EntityRepeat.clear();
        RETIRED.addAll(FILE_HANDLES);
        FILE_HANDLES.clear();
        FILES.clear();
        FILES_SENT.clear();
        atlasLayoutReady = false;
        // Objects reload in place — same map size, fresh GL names.
        resourceIndexSize = -1;
    }

    /** Whether a sprite-table atlas layout has gone out this reload — the
     * gate for {@code TAG_MODEL_FILE} records, whose bake maps face UVs
     * through that sprite table. */
    static volatile boolean atlasLayoutReady;

    static int reserve() {
        if (nextHandle <= 0) {
            throw new IllegalStateException("Entity texture handles exhausted");
        }
        return nextHandle++;
    }

    static Binding capture() {
        return captureUnit(OpenGlHelper.defaultTexUnit);
    }

    /** Emits the blocks atlas layout without waiting for the first terrain
     * bind: {@link RustVulkanMod#pumpWorldFeed} calls this inside
     * {@code loadWorld}'s blocking wait so the stitched atlas is on the wire
     * before the join flood's first sections — terrain never samples the
     * white placeholder. A deferred attempt stays on the normal bind retry. */
    static void prewarmAtlas() {
        if (feed == null || atlasLayoutReady) {
            return;
        }
        int atlas = blocksAtlasId();
        if (atlas == 0 || SENT.contains(atlas)) {
            return;
        }
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int unit = OpenGlHelper.defaultTexUnit;
        if (active != unit) {
            GL13.glActiveTexture(unit);
        }
        int prior = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlas);
        capture();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prior);
        if (active != unit) {
            GL13.glActiveTexture(active);
        }
    }

    /** Same as {@link #capture()} but on an explicit texture unit (GUI stages).
     * Enable/binding come from the stream mirror; the active-unit dance only runs
     * when a texture or sampler actually needs capturing. */
    static Binding captureUnit(int unit) {
        if (GuiCapture.foreign()) {
            return new Binding(0, 0);
        }
        int u = unit - GL13.GL_TEXTURE0;
        if (u >= 0 && u < GlMirror.UNITS && GlStream.live()) {
            if (!GlState.texture2d(u)) {
                return new Binding(0, 0);
            }
            if (unit == OpenGlHelper.lightmapTexUnit) {
                // Rust regenerates vanilla's lightmap from camera scalars; the
                // reserved handle binds it — no GL binding or pixel capture needed.
                return new Binding(LIGHTMAP_TEXTURE_ID, LIGHTMAP_SAMPLER);
            }
            int id = GlState.boundTexture(u);
            if (id == 0) {
                // The mirror lost this bind (raw glBindTexture or a tracking
                // reset) — the unit is enabled, so real GL may still have a
                // texture there. Query it before reporting the unit unbound.
                return captureUnitQuery(unit);
            }
            // Model parts and GUI draws ask for the same bound texture over and over;
            // the last answer holds until any texture table changes (hitId reset).
            int key = id * GlMirror.UNITS + u + 1;
            int slot = (key ^ (key >>> 6)) & (HIT_SLOTS - 1);
            if (HIT_KEY[slot] == key) {
                return HIT_BINDING[slot];
            }
            if (!SENT.contains(id) || !SAMPLERS.containsKey(id)) {
                return captureUnitQuery(unit);
            }
            Integer handle = VERSIONS.get(id);
            int flags = SAMPLERS.getOrDefault(id, 0);
            FRAME_HANDLES.add(handle == null ? 0 : handle);
            Binding binding = new Binding(handle == null ? 0 : handle, flags);
            HIT_KEY[slot] = key;
            HIT_BINDING[slot] = binding;
            return binding;
        }
        return captureUnitQuery(unit);
    }

    /** Direct-mapped cache of {@link #captureUnit}'s fast path keyed by (GL name, unit):
     * GUI draws cycle unit 0 through the font, widget and item textures, which thrashed
     * a per-unit entry. 0 = empty. Reset by every method that changes
     * SENT/VERSIONS/SAMPLERS/FRAME_HANDLES. */
    private static final int HIT_SLOTS = 64;
    private static final int[] HIT_KEY = new int[HIT_SLOTS];
    private static final Binding[] HIT_BINDING = new Binding[HIT_SLOTS];

    private static void forgetHits() {
        java.util.Arrays.fill(HIT_KEY, 0);
        epoch++;
    }

    /** Bumped whenever cached fast-path answers are dropped (incl. every frame end). */
    private static int epoch;

    static int epoch() {
        return epoch;
    }

    /** The real-GL path: switches the active unit to {@code unit}, captures the
     * bound texture's pixels/sampler on first use, restores the unit. */
    private static Binding captureUnitQuery(int unit) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        if (active != unit) {
            GL13.glActiveTexture(unit);
        }
        try {
            // Enables can be elided from the driver (and never reach it GL-less);
            // the mirror holds the logical state whenever the stream is live.
            int u = unit - GL13.GL_TEXTURE0;
            boolean enabled = GlStream.live() && u >= 0 && u < GlMirror.UNITS
                    ? GlState.texture2d(u) : GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
            if (!enabled) {
                return new Binding(0, 0);
            }
            int id = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            if (id == 0) {
                return new Binding(0, 0);
            }
            if (id != 0 && !SENT.contains(id)) {
                forgetHits(); // a capture changes SENT/VERSIONS
                Integer existing = VERSIONS.get(id);
                int handle = handleFor(id, existing);
                CaptureResult result = captureBound(id, handle);
                if (result == CaptureResult.OK) {
                    Integer old = VERSIONS.put(id, handle);
                    if (handle != 0) {
                        HANDLE_GL.put(handle, id);
                    }
                    if (old != null && old != 0 && old != handle) {
                        retire(old);
                    }
                } else if (result == CaptureResult.DEFERRED) {
                    VERSIONS.put(id, handle);
                    if (handle != 0) {
                        HANDLE_GL.put(handle, id);
                    }
                } else {
                    // Overwrite (not putIfAbsent): a stale deferred handle would
                    // bind draws to a texture that never completes.
                    VERSIONS.put(id, 0);
                }
                if (result != CaptureResult.DEFERRED) {
                    SENT.add(id);
                }
            }
            int handle = VERSIONS.get(id);
            int flags = SAMPLERS.computeIfAbsent(id, ignored -> samplerFlags(
                    GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER),
                    GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER),
                    GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S),
                    GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T)));
            FRAME_HANDLES.add(handle);
            return new Binding(handle, flags);
        } finally {
            if (active != unit) {
                GL13.glActiveTexture(active);
            }
        }
    }

    /** Re-captures the default unit's bound texture unconditionally, emitting
     * fresh pixels into the current frame. Framebuffer color attachments
     * (the panorama skybox, map/itemframe surfaces) change every frame, unlike
     * immutable asset textures — the SENT cache would freeze them at first
     * bind. Called from the framebufferRender blit path before the blit draw. */
    static void refreshBound() {
        forgetHits();
        if (feed == null) {
            return;
        }
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int unit = OpenGlHelper.defaultTexUnit;
        if (active != unit) {
            GL13.glActiveTexture(unit);
        }
        try {
            int id = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            if (id <= 0 || FBO_TEX.contains(id)) {
                return; // an FBO lane's content is the GPU replay — never pixels
            }
            int handle = handleFor(id, VERSIONS.get(id));
            CaptureResult result = captureBound(id, handle);
            if (result == CaptureResult.OK) {
                VERSIONS.put(id, handle);
                SENT.add(id);
                FRAME_HANDLES.add(handle);
            } else if (result == CaptureResult.DEFERRED) {
                VERSIONS.put(id, handle);
            }
        } finally {
            if (active != unit) {
                GL13.glActiveTexture(active);
            }
        }
    }

    /** The 2D texture bound on the active unit — mirror when the stream is live. */
    private static int boundTexture2d() {
        return GlStream.live()
                ? GlState.boundTexture(GlState.activeUnit())
                : GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
    }

    /** {@code GlStateManager.glTexImage2D} RETURN: the old copies are
     * invalidated, then the Java renderer takes the new image at the source. */
    public static void imageSpecified(int target, int level, int width, int height, int format, int type,
            java.nio.IntBuffer pixels) {
        changed(target, level);
        if (target == GL11.GL_TEXTURE_2D && level == 0 && !GuiCapture.foreign()) {
            com.rustvulkan.javagpu.JavaTextures.allocated(boundTexture2d(), width, height, format, type, pixels);
        }
    }

    /** The Java renderer's copy was updated in place: {@link #changed} must
     * not throw it away. */
    private static boolean javaCurrent;

    public static void changed(int target, int level) {
        if (GuiCapture.foreign()) {
            return;
        }
        paramVersion++;
        if (target == GL11.GL_TEXTURE_2D && level == 0 && !javaCurrent) {
            com.rustvulkan.javagpu.JavaTextures.invalidate(boundTexture2d());
        }
        if (feed != null && target == GL11.GL_TEXTURE_2D && level == 0 && !SENT.isEmpty()) {
            int bound = boundTexture2d();
            // Only an upload to a texture we captured changes what captureUnit answers.
            if (SENT.remove(bound)) {
                forgetHits();
            }
            DIMENSIONS.remove(bound);
        }
    }

    /** {@code glTexSubImage2D} RETURN: when the update targets a texture we
     * already shipped this version of (and it hasn't been drawn with yet this
     * frame), send just the rectangle instead of invalidating for a full
     * readback on next bind. Every unsupported case keeps the old path. */
    public static void subImage(int target, int level, int x, int y, int width, int height,
            int format, int type, java.nio.IntBuffer pixelsBuffer) {
        if (GuiCapture.foreign()) {
            return;
        }
        javaCurrent = target == GL11.GL_TEXTURE_2D && level == 0 && com.rustvulkan.javagpu.JavaTextures
                .subImage(boundTexture2d(), x, y, width, height, format, type, pixelsBuffer);
        try {
            subImageWire(target, level, x, y, width, height, format, type, pixelsBuffer);
        } finally {
            javaCurrent = false;
        }
    }

    private static void subImageWire(int target, int level, int x, int y, int width, int height,
            int format, int type, java.nio.IntBuffer pixelsBuffer) {
        if (feed == null || target != GL11.GL_TEXTURE_2D || level != 0 || SENT.isEmpty()) {
            return;
        }
        int bound = boundTexture2d();
        if (LAYOUT_ATLASES.contains(bound)) {
            // The atlas shipped its sprite layout: Rust animates the composed
            // copy from the strips itself, so per-tick animation subimages are
            // neither captured nor republished. The real GL upload still ran —
            // untracked FBO draws keep working.
            return;
        }
        if (width <= 0 || height <= 0) {
            return; // zero-sized uploads change nothing
        }
        forgetHits();
        Integer handle = VERSIONS.get(bound);
        if (SENT.contains(bound) && handle != null && handle > 0 && DIMENSIONS.containsKey(bound)
                && !FRAME_HANDLES.contains(handle)
                && format == GL12.GL_BGRA && type == GL12.GL_UNSIGNED_INT_8_8_8_8_REV
                && pixelsBuffer != null && validPixelTransfer()
                && publishRegions(bound, x, y, width, height, pixelsBuffer,
                        new Unpack(GL11.glGetInteger(GL12.GL_UNPACK_ROW_LENGTH),
                                GL11.glGetInteger(GL12.GL_UNPACK_SKIP_ROWS),
                                GL11.glGetInteger(GL12.GL_UNPACK_SKIP_PIXELS),
                                GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT),
                                GL11.glGetBoolean(GL12.GL_UNPACK_SWAP_BYTES)))) {
            return;
        }
        changed(target, level);
    }

    /** Actual GL pixel-transfer state required to trust raw client bytes: no
     * PBO, no map, unit scale, zero bias, and (when ARB_imaging is present) no
     * color tables/convolution/histogram/minmax and an identity color matrix. */
    private static boolean validPixelTransfer() {
        if (GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING) != 0
                || GL11.glGetBoolean(GL11.GL_MAP_COLOR)
                || GL11.glGetFloat(GL11.GL_RED_SCALE) != 1f || GL11.glGetFloat(GL11.GL_GREEN_SCALE) != 1f
                || GL11.glGetFloat(GL11.GL_BLUE_SCALE) != 1f || GL11.glGetFloat(GL11.GL_ALPHA_SCALE) != 1f
                || GL11.glGetFloat(GL11.GL_RED_BIAS) != 0f || GL11.glGetFloat(GL11.GL_GREEN_BIAS) != 0f
                || GL11.glGetFloat(GL11.GL_BLUE_BIAS) != 0f || GL11.glGetFloat(GL11.GL_ALPHA_BIAS) != 0f) {
            return false;
        }
        if (GL.getCapabilities().GL_ARB_imaging) {
            if (GL11.glIsEnabled(ARBImaging.GL_COLOR_TABLE)
                    || GL11.glIsEnabled(ARBImaging.GL_POST_CONVOLUTION_COLOR_TABLE)
                    || GL11.glIsEnabled(ARBImaging.GL_POST_COLOR_MATRIX_COLOR_TABLE)
                    || GL11.glIsEnabled(ARBImaging.GL_CONVOLUTION_1D)
                    || GL11.glIsEnabled(ARBImaging.GL_CONVOLUTION_2D)
                    || GL11.glIsEnabled(ARBImaging.GL_SEPARABLE_2D)
                    || GL11.glIsEnabled(ARBImaging.GL_HISTOGRAM)
                    || GL11.glIsEnabled(ARBImaging.GL_MINMAX)) {
                return false;
            }
            for (int mode : new int[] {ARBImaging.GL_POST_CONVOLUTION_RED_SCALE,
                    ARBImaging.GL_POST_CONVOLUTION_GREEN_SCALE, ARBImaging.GL_POST_CONVOLUTION_BLUE_SCALE,
                    ARBImaging.GL_POST_CONVOLUTION_ALPHA_SCALE,
                    ARBImaging.GL_POST_COLOR_MATRIX_RED_SCALE, ARBImaging.GL_POST_COLOR_MATRIX_GREEN_SCALE,
                    ARBImaging.GL_POST_COLOR_MATRIX_BLUE_SCALE, ARBImaging.GL_POST_COLOR_MATRIX_ALPHA_SCALE}) {
                if (GL11.glGetFloat(mode) != 1f) {
                    return false;
                }
            }
            for (int mode : new int[] {ARBImaging.GL_POST_CONVOLUTION_RED_BIAS,
                    ARBImaging.GL_POST_CONVOLUTION_GREEN_BIAS, ARBImaging.GL_POST_CONVOLUTION_BLUE_BIAS,
                    ARBImaging.GL_POST_CONVOLUTION_ALPHA_BIAS,
                    ARBImaging.GL_POST_COLOR_MATRIX_RED_BIAS, ARBImaging.GL_POST_COLOR_MATRIX_GREEN_BIAS,
                    ARBImaging.GL_POST_COLOR_MATRIX_BLUE_BIAS, ARBImaging.GL_POST_COLOR_MATRIX_ALPHA_BIAS}) {
                if (GL11.glGetFloat(mode) != 0f) {
                    return false;
                }
            }
            IMAGING_MATRIX.clear();
            GL11.glGetFloatv(ARBImaging.GL_COLOR_MATRIX, IMAGING_MATRIX);
            for (int i = 0; i < 16; i++) {
                if (IMAGING_MATRIX.get(i) != (i % 5 == 0 ? 1f : 0f)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Publishes one validated rectangle as tag-36 records on the NATIVE handle.
     * The full source span is checked before any record is written — a partial
     * publish is impossible. Pure: no GL, package-visible for the bridge. */
    static boolean publishRegions(int glId, int x, int y, int width, int height,
            java.nio.IntBuffer pixels, Unpack unpack) {
        if (feed == null || !SENT.contains(glId)) {
            return false;
        }
        Integer handle = VERSIONS.get(glId);
        Size size = DIMENSIONS.get(glId);
        if (handle == null || handle <= 0 || size == null || !size.rgba8
                || FRAME_HANDLES.contains(handle)) {
            return false;
        }
        if (x < 0 || y < 0 || width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE
                || (long) x + width > size.width || (long) y + height > size.height) {
            return false;
        }
        // Validate the ENTIRE source span before any record is written.
        if (layout(pixels, width, height, unpack.rowLength, unpack.skipRows,
                unpack.skipPixels, unpack.alignment, unpack.swapBytes) == null) {
            return false;
        }
        int rowsPerChunk = Math.max(1, CHUNK_BYTES / (width * 4));
        int rows = 0;
        while (rows < height) {
            int chunk = Math.min(height - rows, rowsPerChunk);
            byte[] rgba = regionBytes(pixels, width, chunk,
                    unpack.rowLength, unpack.skipRows + rows, unpack.skipPixels,
                    unpack.alignment, unpack.swapBytes);
            if (rgba == null) {
                return false; // unreachable given the full-span check above
            }
            feed.textureRegion(handle, x, y + rows, width, chunk, rgba);
            rows += chunk;
        }
        return true;
    }

    /** Byte layout of one source span: [startByte, rowStrideBytes, endByte] or
     * {@code null} on any invalid/overflowing parameter. */
    private static long[] layout(java.nio.IntBuffer pixels, int width, int height,
            int rowLength, int skipRows, int skipPixels, int alignment, boolean swap) {
        if (pixels == null || width <= 0 || height <= 0 || skipRows < 0 || skipPixels < 0
                || rowLength < 0 || (alignment != 1 && alignment != 2 && alignment != 4 && alignment != 8)) {
            return null;
        }
        try {
            int rowPixels = rowLength == 0 ? width : rowLength;
            long rowStride = Math.addExact(Math.multiplyExact((long) rowPixels, 4L), alignment - 1L) / alignment * alignment;
            long start = Math.addExact(Math.addExact(
                    Math.multiplyExact((long) pixels.position(), 4L),
                    Math.multiplyExact((long) skipRows, rowStride)),
                    Math.multiplyExact((long) skipPixels, 4L));
            long end = Math.addExact(start, Math.addExact(
                    Math.multiplyExact((long) (height - 1), rowStride),
                    Math.multiplyExact((long) width, 4L)));
            if (start < 0 || end > (long) pixels.limit() * 4L) {
                return null;
            }
            return new long[] {start, rowStride, end};
        } catch (ArithmeticException overflow) {
            return null;
        }
    }

    /** Converts the supported BGRA/8_8_8_8_REV client memory to RGBA, honouring
     * the actual unpack layout. {@code null} = unsupported/invalid. */
    static byte[] regionBytes(java.nio.IntBuffer pixels, int width, int height,
            int rowLength, int skipRows, int skipPixels, int alignment, boolean swapBytes) {
        long[] span = layout(pixels, width, height, rowLength, skipRows, skipPixels, alignment, swapBytes);
        if (span == null || (long) width * height * 4 > CHUNK_BYTES) {
            return null;
        }
        long start = span[0];
        long rowStride = span[1];
        byte[] out = new byte[width * height * 4];
        boolean nativeOrder = pixels.order() == java.nio.ByteOrder.nativeOrder();
        for (int row = 0; row < height; row++) {
            long rowBase = start + (long) row * rowStride;
            for (int px = 0; px < width; px++) {
                int argb = pixels.get((int) ((rowBase + (long) px * 4) / 4));
                if (!nativeOrder) {
                    argb = Integer.reverseBytes(argb);
                }
                if (swapBytes) {
                    argb = Integer.reverseBytes(argb);
                }
                int i = (row * width + px) * 4;
                out[i] = (byte) (argb >>> 16);
                out[i + 1] = (byte) (argb >>> 8);
                out[i + 2] = (byte) argb;
                out[i + 3] = (byte) (argb >>> 24);
            }
        }
        return out;
    }

    /** The hooks know the new value, so the bound texture's cached sampler flags are
     * updated in place: vanilla re-sets the atlas blur/mipmap filters every frame, and
     * dropping the entry made the next draw re-query all four parameters. */
    public static void parameterChanged(int target, int parameter, int value) {
        if (target == GL11.GL_TEXTURE_2D && (parameter == GL11.GL_TEXTURE_MIN_FILTER || parameter == GL11.GL_TEXTURE_MAG_FILTER
                || parameter == GL11.GL_TEXTURE_WRAP_S || parameter == GL11.GL_TEXTURE_WRAP_T)) {
            com.rustvulkan.javagpu.JavaTextures.samplerChanged(boundTexture2d());
        }
        if (GuiCapture.foreign()) {
            return;
        }
        paramVersion++;
        if (feed == null || target != GL11.GL_TEXTURE_2D || SAMPLERS.isEmpty()) {
            return;
        }
        int id = boundTexture2d();
        Integer cached = SAMPLERS.get(id);
        if (cached == null) {
            return;
        }
        int flags = cached;
        switch (parameter) {
            case GL11.GL_TEXTURE_MIN_FILTER -> flags = (flags & ~(1 | 64 | 128)) | (samplerFlags(value, 0, 0, 0) & (1 | 64 | 128));
            case GL11.GL_TEXTURE_MAG_FILTER -> flags = (flags & ~2) | (value == GL11.GL_LINEAR ? 2 : 0);
            case GL11.GL_TEXTURE_WRAP_S -> flags = (flags & ~(3 << 2)) | (wrapMode(value) << 2);
            case GL11.GL_TEXTURE_WRAP_T -> flags = (flags & ~(3 << 4)) | (wrapMode(value) << 4);
            default -> {
                return;
            }
        }
        if (flags != cached) {
            SAMPLERS.put(id, flags);
            forgetHits();
            // Sampler words are baked into cached draw records.
            EntityRepeat.clear();
        }
    }

    public static void deleted(int id) {
        forgetHits();
        com.rustvulkan.javagpu.JavaTextures.invalidate(id);
        com.rustvulkan.javagpu.JavaTextures.dropMips(id);
        if (GuiCapture.foreign()) {
            return;
        }
        SENT.remove(id);
        LAYOUT_ATLASES.remove(id);
        FBO_TEX.remove(id);
        SAMPLERS.remove(id);
        DIMENSIONS.remove(id);
        RESOURCES.remove(id);
        RESOURCE_OWNERS.remove(id);
        Integer handle = VERSIONS.remove(id);
        if (handle != null) {
            retire(handle);
            // A repeat window may still reference this handle; the delete record
            // would otherwise retire the texture underneath every later replay.
            EntityRepeat.clear();
        }
    }

    /** Handles drawn so far this frame — what a retained GUI segment recorded
     * now may reference (a superset: earlier draws' handles ride along). */
    static Set<Integer> frameHandles() {
        return new HashSet<>(FRAME_HANDLES);
    }

    /** A replayed segment still draws these this frame: keeps retired
     * versions alive exactly as if the draws had been re-emitted. */
    static void keep(Set<Integer> handles) {
        // Only adds frame handles: cached fast-path answers stay valid.
        FRAME_HANDLES.addAll(handles);
    }

    static void finishFrame() {
        forgetHits();
        // Snapshot: feed.begin can synchronously recover a full ring and reset
        // these collections mid-iteration.
        for (Integer handle : new java.util.ArrayList<>(RETIRED)) {
            if (!FRAME_HANDLES.contains(handle)) {
                feed.begin(FeedBuffer.TAG_ENTITY_TEXTURE_DELETE, 8).putInt(handle);
            }
        }
        RETIRED.retainAll(FRAME_HANDLES);
        FRAME_HANDLES.clear();
    }

    /** Whether the texture behind {@code handle} has no alpha channel — the GUI
     * draw record's TEXTURE_RGB flag. False for uncaptured handles. */
    static boolean noAlpha(int handle) {
        return NO_ALPHA.contains(handle);
    }

    public static int samplerFlags(int min, int mag, int wrapS, int wrapT) {
        boolean linear = min == GL11.GL_LINEAR || min == GL11.GL_LINEAR_MIPMAP_NEAREST || min == GL11.GL_LINEAR_MIPMAP_LINEAR;
        boolean mipmap = min >= GL11.GL_NEAREST_MIPMAP_NEAREST && min <= GL11.GL_LINEAR_MIPMAP_LINEAR;
        boolean mipLinear = min == GL11.GL_NEAREST_MIPMAP_LINEAR || min == GL11.GL_LINEAR_MIPMAP_LINEAR;
        return (linear ? 1 : 0) | (mag == GL11.GL_LINEAR ? 2 : 0) | (mipmap ? 64 : 0) | (mipLinear ? 128 : 0)
                | (wrapMode(wrapS) << 2) | (wrapMode(wrapT) << 4);
    }

    private static int wrapMode(int mode) {
        return switch (mode) {
            case GL11.GL_CLAMP, GL12.GL_CLAMP_TO_EDGE, GL13.GL_CLAMP_TO_BORDER -> 1;
            case GL14.GL_MIRRORED_REPEAT -> 2;
            default -> 0;
        };
    }

    /** {@code TextureManager.bindTexture(ResourceLocation)} return hook. An
     * exact {@link SimpleTexture} is a file-backed asset — remember its path so
     * capture emits a resource record and Rust decodes the image itself.
     * Anything else (dynamic, downloaded, atlas, subclassed) clears any stale
     * association under the reused GL name. */
    /** GL name -> the texture object {@link #resourceBound} last recorded for it. */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object> RESOURCE_OWNERS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    public static void resourceBound(ITextureObject object) {
        // RESOURCES only feeds the capture slow path: the fast-path hits stay valid.
        if (!(object instanceof AbstractTexture texture)) {
            return;
        }
        int id = texture.getGlTextureId();
        if (id == 0) {
            return;
        }
        // Called on every bindTexture: skip the path rebuild for the texture already
        // recorded under this GL name.
        if (RESOURCE_OWNERS.get(id) == texture) {
            return;
        }
        RESOURCE_OWNERS.put(id, texture);
        if (texture.getClass() == SimpleTexture.class) {
            ResourceLocation location = ((SimpleTextureAccessor) texture).rvLocation();
            RESOURCES.put(id, "assets/" + location.getNamespace() + "/" + location.getPath());
        } else {
            RESOURCES.remove(id);
        }
    }

    /** Mods binding GL names directly never reach the bindTexture hook —
     * rebuild the GL-name→path index from TextureManager's map when it grows,
     * so file-backed SimpleTextures still take the tag-28 path. */
    private static int resourceIndexSize = -1;

    private static void scanResourceIndex() {
        Map<ResourceLocation, ITextureObject> objects =
                ((TextureManagerAccessor) Minecraft.getMinecraft().getTextureManager()).rvTextureObjects();
        if (objects == null || objects.size() == resourceIndexSize) {
            return;
        }
        resourceIndexSize = objects.size();
        RESOURCES.clear();
        RESOURCE_OWNERS.clear();
        for (ITextureObject object : objects.values()) {
            if (object != null && object.getClass() == SimpleTexture.class) {
                int id = ((AbstractTexture) object).getGlTextureId();
                if (id != 0) {
                    ResourceLocation location = ((SimpleTextureAccessor) object).rvLocation();
                    RESOURCES.put(id, "assets/" + location.getNamespace() + "/" + location.getPath());
                }
            }
        }
    }

    private enum CaptureResult { OK, FAILED, DEFERRED }

    /** Rate-limits deferral reports: a starved texture retries every bind, which
     * would otherwise log once per frame. */
    private static final Map<Integer, Long> DEFER_LOGGED = new HashMap<>();

    private static void deferLog(int glId, int handle, int width, int height, int total, String where) {
        if (!Boolean.getBoolean("rustvulkan.stats")) {
            return;
        }
        long now = System.nanoTime();
        Long last = DEFER_LOGGED.get(glId);
        if (last != null && now - last < 2_000_000_000L) {
            return;
        }
        DEFER_LOGGED.put(glId, now);
        RustVulkanMod.LOGGER.info("texture capture deferred gl={} handle={} {}x{} total={} at {}: headroom={} free={} staged={}",
                glId, handle, width, height, total, where,
                feed.headroom(), NativeRender.freeSpace(), feed.position());
    }

    /** The blocks atlas' current GL name — queried every call so F3+T's new
     * name is recognised immediately (a stale cache would let the rebuilt
     * atlas slip into the pixel-readback path and leave terrain bound to the
     * deleted texture). Runs on first use per texture, not per bind. */
    private static int blocksAtlasId() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.getTextureMapBlocks() != null) {
                return mc.getTextureMapBlocks().getGlTextureId();
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** TextureMap's post-stitch sprite table — private in vanilla, so MCP name
     * first then the SRG name (same fallback chain as VertexBufferMixin).
     * Null only when the field itself is unreadable; the map may be empty
     * mid-stitch, which the caller treats as retryable. */
    /** `TextureMap.loadTextureAtlas` tail: snapshot every uploaded sprite's
     * strip before ModelBakery frees static frame data — the strips ship as
     * TAG_ATLAS_SPRITE records at bind, so Rust pastes vanilla's exact pixels
     * instead of re-decoding ~500 PNGs. */
    public static void atlasStitched(TextureMap map) {
        forgetHits();
        Map<?, ?> sprites = uploadedSprites(map);
        if (sprites != null) {
            AtlasSprites.stash(map.getGlTextureId(), sprites);
        }
    }

    static Map<?, ?> uploadedSprites(TextureMap map) {
        for (String name : new String[]{"mapUploadedSprites", "field_94252_e"}) {
            try {
                java.lang.reflect.Field f = TextureMap.class.getDeclaredField(name);
                f.setAccessible(true);
                if (f.get(map) instanceof Map<?, ?> m) {
                    return m;
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return null;
    }

    /** `TextureAtlasSprite.rotated` — private field, read once via reflection. */
    private static boolean spriteRotated(Object sprite) {
        if (!rotatedFieldResolved) {
            rotatedFieldResolved = true;
            for (String name : new String[]{"rotated", "field_130222_e"}) {
                try {
                    rotatedField = sprite.getClass().getDeclaredField(name);
                    rotatedField.setAccessible(true);
                    break;
                } catch (NoSuchFieldException ignored) {
                }
            }
        }
        try {
            return rotatedField != null && rotatedField.getBoolean(sprite);
        } catch (ReflectiveOperationException ignored) {
            return false;
        }
    }

    /** {@link #emitAtlasLayout} outcome: the layout record went out, the bound
     * texture isn't the atlas at all, the attempt should be retried on the next
     * bind, or the sprite table is permanently unreadable (readback fallback). */
    private enum AtlasEmit { OK, NOT_ATLAS, RETRY, FALLBACK }

    /** Emits the blocks atlas as a sprite-layout record instead of a pixel
     * readback: Rust stitches the identical atlas from local PNGs with
     * per-sprite mip chains — removing the ~1.3 MiB GL readback and the
     * cross-sprite bleeding a whole-image downsample produces. */
    private static AtlasEmit emitAtlasLayout(int glId, int handle, int width, int height) {
        TextureMap map;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            map = mc == null ? null : mc.getTextureMapBlocks();
        } catch (Throwable t) {
            return AtlasEmit.FALLBACK;
        }
        // blocksAtlasId() just produced this id, so a mismatch means the
        // TextureMap moved on between the two queries — capture the bound
        // texture plainly, without marking it as the atlas.
        if (map == null || map.getGlTextureId() != glId) {
            if (Boolean.getBoolean("rustvulkan.stats")) {
                RustVulkanMod.LOGGER.info("atlas layout gl={}: not the atlas (map={})",
                        glId, map == null ? -1 : map.getGlTextureId());
            }
            return AtlasEmit.NOT_ATLAS;
        }
        Map<?, ?> sprites = uploadedSprites(map);
        if (sprites == null) {
            // The private table can't be read at all — permanent; the readback
            // fallback is the only way pixels reach Rust.
            if (Boolean.getBoolean("rustvulkan.stats")) {
                RustVulkanMod.LOGGER.info("atlas layout gl={}: sprite table unreadable", glId);
            }
            return AtlasEmit.FALLBACK;
        }
        if (sprites.isEmpty()) {
            // Mid-stitch: the table fills before the atlas is bound again.
            return AtlasEmit.RETRY;
        }
        // The stub defaults MAX_LEVEL to the GL constant 1000 when the app
        // never set it; clamp by the computed chain length (the native
        // decoder's max_levels) so the flags word stays valid either way.
        int levels = Math.max(1, Math.min(16, Math.min(
                GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL) + 1,
                32 - Integer.numberOfLeadingZeros(Math.max(width, height)))));
        java.util.List<byte[]> names = new java.util.ArrayList<>(sprites.size());
        java.util.List<int[]> rows = new java.util.ArrayList<>(sprites.size());
        long payload = 20;
        for (Object value : sprites.values()) {
            TextureAtlasSprite s = (TextureAtlasSprite) value;
            byte[] name = s.getIconName().getBytes(StandardCharsets.UTF_8);
            names.add(name);
            rows.add(new int[]{s.getOriginX(), s.getOriginY(), s.getIconWidth(),
                    s.getIconHeight(), spriteRotated(s) ? 1 : 0});
            payload += 24L + name.length;
        }
        if (feed.headroom() < payload + 64 || !AtlasSprites.emit(feed, glId, sprites.values(), width, height)
                || feed.headroom() < payload + 64) {
            if (Boolean.getBoolean("rustvulkan.stats")) {
                RustVulkanMod.LOGGER.info("atlas layout gl={}: no ring headroom ({})", glId, payload);
            }
            return AtlasEmit.RETRY;
        }
        int min = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        boolean mipmap = min >= GL11.GL_NEAREST_MIPMAP_NEAREST && min <= GL11.GL_LINEAR_MIPMAP_LINEAR;
        boolean mipLinear = min == GL11.GL_NEAREST_MIPMAP_LINEAR || min == GL11.GL_LINEAR_MIPMAP_LINEAR;
        feed.begin(FeedBuffer.TAG_ATLAS_LAYOUT, 4 + payload)
                .putInt(handle).putInt(width).putInt(height)
                .putInt((mipmap ? 64 : 0) | (mipLinear ? 128 : 0) | ((levels - 1) << 8))
                .putInt(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            int[] r = rows.get(i);
            feed.putString(names.get(i))
                    .putInt(r[0]).putInt(r[1]).putInt(r[2]).putInt(r[3]).putInt(r[4]);
        }
        if (Boolean.getBoolean("rustvulkan.stats")) {
            RustVulkanMod.LOGGER.info("atlas layout gl={} -> handle {} {}x{} sprites={} levels={}",
                    glId, handle, width, height, rows.size(), levels);
        }
        LAYOUT_ATLASES.add(glId);
        return AtlasEmit.OK;
    }

    /** Level 0 of the bound 2D texture as tightly packed RGBA, with the pixel
     * pack state and pack-buffer binding preserved. */
    public static ByteBuffer readBoundLevel0(int width, int height) {
        ByteBuffer out = BufferUtils.createByteBuffer(width * height * 4);
        int[] pack = new int[PACK_PARAMETERS.length];
        for (int i = 0; i < pack.length; i++) {
            pack[i] = GL11.glGetInteger(PACK_PARAMETERS[i]);
        }
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            for (int i = 0; i < pack.length; i++) {
                GL11.glPixelStorei(PACK_PARAMETERS[i], i == 0 ? 1 : 0);
            }
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, out);
        } finally {
            for (int i = 0; i < pack.length; i++) {
                GL11.glPixelStorei(PACK_PARAMETERS[i], pack[i]);
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
        }
        return out;
    }

    /** The blocks-atlas handle without the sprite table (zero sprites): marks
     * the readback texture that follows as the atlas terrain should bind. */
    private static void emitAtlasMarker(int handle, int width, int height) {
        if (feed.headroom() < 24 + 64) {
            return; // no room: the readback defers anyway, and the marker retries with it
        }
        feed.begin(FeedBuffer.TAG_ATLAS_LAYOUT, 24)
                .putInt(handle).putInt(width).putInt(height).putInt(0).putInt(0);
    }

    private static CaptureResult captureBound(int glId, int handle) {
        if (FBO_TEX.contains(glId)) {
            // The colour attachment ships as a GPU render target (declared by
            // fboTexture's TAG_FBO_TEXTURE): no pixel readback, no data chunks.
            return CaptureResult.OK;
        }
        int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) {
            RustVulkanMod.LOGGER.warn("Skipping entity texture {} with unsupported dimensions {}x{}", glId, width, height);
            return CaptureResult.FAILED;
        }
        // Only plain 8-bit RGBA storage can be patched with raw RGBA bytes —
        // GL_RGBA (6408, unsized) or GL_RGBA8 with all four channel sizes 8.
        int internal = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        int alphaSize = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_ALPHA_SIZE);
        boolean rgba8 = (internal == GL11.GL_RGBA || internal == GL11.GL_RGBA8)
                && GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_RED_SIZE) == 8
                && GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_GREEN_SIZE) == 8
                && GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_BLUE_SIZE) == 8
                && alphaSize == 8;
        if (alphaSize == 0) {
            NO_ALPHA.add(handle);
        }
        String resource = RESOURCES.get(glId);
        if (resource != null) {
            // The tag-28 record must reach Rust after its file data — shipping
            // the resource (roots + bytes) ahead of the record guarantees it.
            RustVulkanMod.ensureAssetFile(resource);
            if (FILES_SENT.add(handle)) {
                byte[] bytes = resource.getBytes(StandardCharsets.UTF_8);
                feed.begin(FeedBuffer.TAG_RESOURCE_TEXTURE, 12L + bytes.length).putInt(handle).putString(bytes);
            }
            DIMENSIONS.put(glId, new Size(width, height, rgba8));
            return CaptureResult.OK;
        }
        // The blocks atlas ships its sprite layout, not pixels: Rust rebuilds
        // the identical atlas (vanilla's stitch output) from asset PNGs — the
        // roots it resolves through must already be on the wire.
        if (glId == blocksAtlasId()) {
            RustVulkanMod.ensureAssetRoots();
            switch (emitAtlasLayout(glId, handle, width, height)) {
                case OK -> {
                    atlasLayoutReady = true;
                    DIMENSIONS.put(glId, new Size(width, height, rgba8));
                    return CaptureResult.OK;
                }
                case RETRY -> {
                    // Transient (mid-stitch table, ring headroom): retry on the
                    // next bind rather than paying the readback.
                    return CaptureResult.DEFERRED;
                }
                case FALLBACK ->
                    // The sprite table is permanently unreadable — read the
                    // pixels back, still marking the handle as the blocks
                    // atlas (terrain binds it): a zero-sprite layout record.
                    emitAtlasMarker(handle, width, height);
                case NOT_ATLAS -> {
                    // Some other texture under a reused name: plain readback.
                }
            }
        }
        int size = width * height * 4;
        int min = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        boolean mipmap = min >= GL11.GL_NEAREST_MIPMAP_NEAREST && min <= GL11.GL_LINEAR_MIPMAP_LINEAR;
        boolean mipLinear = min == GL11.GL_NEAREST_MIPMAP_LINEAR || min == GL11.GL_LINEAR_MIPMAP_LINEAR;
        // Mipmapped GL textures already hold the real per-level images (the
        // block atlas gets per-sprite chains from TextureMap). Read them back
        // instead of synthesising — a whole-image downsample bleeds across
        // sprite borders at deep levels. Bits 8-11 of the def flags carry
        // levels-1; the chunks simply concatenate each level after level 0.
        int total = size;
        int levels = 1;
        int[] levelBytes = new int[16];
        levelBytes[0] = size;
        if (mipmap) {
            // The GL-less stub answers max(dim>>l, 1) at every level instead of
            // the real driver's 0-past-the-chain, so the loop bound is the
            // computed chain length (same formula as the native decoder's
            // max_levels) rather than trusting the reported dims alone.
            int maxLevels = 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
            for (int l = 1; l < maxLevels && l < levelBytes.length; l++) {
                int lw = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, l, GL11.GL_TEXTURE_WIDTH);
                int lh = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, l, GL11.GL_TEXTURE_HEIGHT);
                if (lw <= 0 || lh <= 0 || lw != Math.max(width >> l, 1) || lh != Math.max(height >> l, 1)) {
                    break;
                }
                levelBytes[l] = lw * lh * 4;
                total += levelBytes[l];
                levels++;
            }
        }
        // A stalled consumer makes the ring drop mid-texture, corrupting the
        // stream and wasting the readback — defer until headroom returns and
        // retry on the next bind/blit instead.
        if (feed.headroom() < Math.min(total, CHUNK_BYTES) + 64) {
            deferLog(glId, handle, width, height, total, "entry");
            return CaptureResult.DEFERRED;
        }
        if (pixels == null || pixels.capacity() < total) {
            pixels = BufferUtils.createByteBuffer(total);
        }
        pixels.clear().limit(total);
        int[] pack = new int[PACK_PARAMETERS.length];
        for (int i = 0; i < pack.length; i++) {
            pack[i] = GL11.glGetInteger(PACK_PARAMETERS[i]);
        }
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            for (int i = 0; i < pack.length; i++) {
                GL11.glPixelStorei(PACK_PARAMETERS[i], i == 0 ? 1 : 0);
            }
            int offset = 0;
            for (int l = 0; l < levels; l++) {
                pixels.limit(offset + levelBytes[l]).position(offset);
                if (l > 0) {
                    // The GL-less stub stores level 0 only: getTexImage above
                    // it is a silent no-op. Sentinel-fill first so an
                    // unwritten region is detectable; a real chain level is
                    // never uniformly the sentinel byte.
                    for (int i = offset; i < offset + levelBytes[l]; i++) {
                        pixels.put(i, MIP_SENTINEL);
                    }
                }
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, l, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                if (l > 0 && mipRegionUntouched(pixels, offset, levelBytes[l])) {
                    // Nothing was read: truncate the chain. Rust generates
                    // mip levels it doesn't receive (atlas::mip_chain).
                    levels = l;
                    total = offset;
                    break;
                }
                offset += levelBytes[l];
            }
        } finally {
            for (int i = 0; i < pack.length; i++) {
                GL11.glPixelStorei(PACK_PARAMETERS[i], pack[i]);
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
        }
        if (Boolean.getBoolean("rustvulkan.stats")) {
            RustVulkanMod.LOGGER.debug("texture capture gl={} -> handle {} {}x{}", glId, handle, width, height);
        }
        // feed.begin can synchronously recover a full ring -> reset() nulls
        // `pixels` mid-emit; the local keeps the read-back image valid.
        ByteBuffer image = pixels;
        // Bits 6/7 of the definition flags word: the captured MIN_FILTER is
        // mipmapped, and its mip interpolation is linear. Bits 8-11 carry the
        // count of captured mip levels minus one — levels after 0 are read
        // back from GL (exact per-sprite chains); Rust only synthesises a
        // chain when the flag is set but no captured levels arrived.
        feed.begin(FeedBuffer.TAG_ENTITY_TEXTURE, 20).putInt(handle).putInt(width).putInt(height)
                .putInt((mipmap ? 64 : 0) | (mipLinear ? 128 : 0) | ((levels - 1) << 8));
        for (int offset = 0; offset < total; offset += CHUNK_BYTES) {
            int count = Math.min(CHUNK_BYTES, total - offset);
            if (feed.headroom() < count + 24) {
                deferLog(glId, handle, width, height, total, "chunk@" + offset);
                return CaptureResult.DEFERRED;
            }
            feed.begin(FeedBuffer.TAG_ENTITY_TEXTURE_DATA, 16L + count)
                    .putInt(handle).putInt(offset).putInt(count).putBytes(image.slice(offset, count));
        }
        DIMENSIONS.put(glId, new Size(width, height, rgba8));
        return CaptureResult.OK;
    }

    /** True when a sentinel-filled mip region still holds only the sentinel
     * — i.e. `glGetTexImage` wrote nothing there. Samples 16 spread bytes; a
     * genuinely uniform level of the sentinel value is astronomically
     * unlikely and would just truncate the chain to a regenerable prefix. */
    private static boolean mipRegionUntouched(ByteBuffer pixels, int offset, int bytes) {
        int stride = Math.max(1, bytes / 16);
        for (int i = 0; i < 16; i++) {
            int at = Math.min(offset + i * stride, offset + bytes - 1);
            if (pixels.get(at) != MIP_SENTINEL) {
                return false;
            }
        }
        return true;
    }
}
