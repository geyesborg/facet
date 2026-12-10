/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.VertexFormat;

/**
 * M4 step 1: observe what the game's entity, tile-entity and particle renderers emit each frame.
 * Vanilla model boxes are compiled into GL display lists once ({@code ModelRenderer}) and
 * replayed with {@code callList}, so two things are recorded: list contents at compile time
 * (through {@code Tessellator.draw} while a list is being compiled) and each list call with the
 * state it runs under. Immediate draws (particles, TESRs, item renderers) go through
 * {@code Tessellator.draw} directly.
 *
 * <p>For now this only counts and, with {@code -Drustvulkan.dumpEntities=true}, logs a summary
 * every 100 frames. Sending the data to Rust is the next step.
 */
public final class EntityCapture {

    private static final boolean DUMP = Boolean.getBoolean("rustvulkan.dumpEntities");
    /** Bounded one-shot diagnostics — off unless {@code -Drustvulkan.stats}. */
    private static final boolean STATS = Boolean.getBoolean("rustvulkan.stats");
    /** Per-draw signature logging for mod-compat investigation — off unless
     * {@code -Drustvulkan.drawprobe} ({@code drawprobe=true} in
     * rustvulkan-dev.properties). Bounded to a few hundred lines total. */
    /** Lazily evaluated — EntityCapture class-loads before DevAuto reads
     * rustvulkan-dev.properties, so a static-final flag would stick false. */
    private static volatile Boolean drawProbeOn;

    private static boolean drawProbeOn() {
        Boolean b = drawProbeOn;
        if (b == null) {
            b = Boolean.getBoolean("rustvulkan.drawprobe");
            drawProbeOn = b;
        }
        return b;
    }

    private static int drawProbeLeft = 400;

    private static void drawProbe(String kind, int id, int mode, int verts, int stride,
            int[] elements, int elementCount, int texture) {
        if (!drawProbeOn()) {
            return;
        }
        if (drawProbeLeft <= 0) {
            return;
        }
        drawProbeLeft--;
        StringBuilder el = new StringBuilder();
        for (int i = 0; i < elementCount; i += 4) {
            el.append('[').append(elements[i]).append(',').append(elements[i + 1])
                    .append(',').append(elements[i + 2]).append('@').append(elements[i + 3]).append(']');
        }
        RustVulkanMod.LOGGER.info("drawprobe {} f={} id={} mode={} verts={} stride={} elem={} tex={}",
                kind, frames, id, mode, verts, stride, el, texture);
    }

    /** Set while RenderGlobal.renderEntities / ParticleManager.renderParticles run. */
    private static boolean inEntityPass;
    /** Nesting depth of Tessellator.draw — those draws are captured at the tessellator
     *  hook, so the WorldVertexBufferUploader hook skips them and only captures
     *  draws that bypass the tessellator (the fast-TESR batch). */
    private static int tessDrawDepth;
    public static boolean inTessDraw() { return tessDrawDepth > 0; }
    public static void tessDrawEnter() { tessDrawDepth++; }
    public static void tessDrawExit() { tessDrawDepth--; }
    /** One frame per client tick is recorded (the feed flushes per tick; Rust uses the latest frame). */
    private static boolean armed;
    private static boolean recording;
    /** Frames skipped because Rust was backlogged (see {@link NativeRender#backlogged}). */
    static long skippedFrames;
    /** Bounded skip reporting: the last count logged and the next allowed log time. */
    private static long skippedLogged;
    private static long nextSkipLog;

    static boolean armed() {
        return armed;
    }
    private static boolean nativeEntity;
    /** Display list being compiled by ModelRenderer (0 when none). */
    private static int compilingList;

    private static int frameDraws;
    /** Retained mesh pool for generic entity-pass Tessellator draws (items, particles,
     * TESRs, damaged-block overlay): slot index = draw order within the frame. */
    private static final List<DynamicMesh> PASS_MESHES = new ArrayList<>();
    private static int passDraws;
    private static int frameVertices;
    private static int frameListCalls;
    private static int compiledLists;
    private static int frames;
    private static FeedBuffer feed;
    private static final it.unimi.dsi.fastutil.ints.IntSet SENT_LISTS = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectMap<List<CapturedDraw>> LISTS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    private static final it.unimi.dsi.fastutil.ints.Int2IntMap WIRE_LISTS = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    private static int nextList = 1;

    private static int wireList(int list) {
        return WIRE_LISTS.computeIfAbsent(list, ignored -> reserveMesh());
    }

    static int reserveMesh() {
        if (nextList <= 0) {
            throw new IllegalStateException("Entity mesh handles exhausted");
        }
        return nextList++;
    }

    record CapturedDraw(int mode, int vertices, int stride, int[] elements, byte[] bytes) {
        boolean sameGeometry(CapturedDraw other) {
            return other != null && mode == other.mode && vertices == other.vertices && stride == other.stride
                    && java.util.Arrays.equals(elements, other.elements) && java.util.Arrays.equals(bytes, other.bytes);
        }

        void write(int list) {
            writeHandle(feed, wireList(list));
        }

        /** Writes the geometry under an explicit native handle (no wireList remapping). */
        void writeHandle(FeedBuffer target, int wireHandle) {
            target.begin(FeedBuffer.TAG_GL_LIST, 28L + 4L * elements.length + bytes.length)
                    .putInt(wireHandle).putInt(mode).putInt(vertices).putInt(stride).putInt(elements.length / 4)
                    .putInts(elements, elements.length).putInt(bytes.length).putBytes(bytes);
        }
    }

    /** Retained dynamic mesh on a stable native handle: emits RESET+geometry only when
     * the captured vertex data actually changes, and RESET again when retired. */
    static final class DynamicMesh {
        final int handle;
        private CapturedDraw previous;

        DynamicMesh(int handle) {
            this.handle = handle;
        }

        boolean update(FeedBuffer target, CapturedDraw next) {
            if (next == null) {
                return false;
            }
            if (!next.sameGeometry(previous)) {
                target.begin(FeedBuffer.TAG_GL_LIST_RESET, 8).putInt(handle);
                next.writeHandle(target, handle);
                previous = next;
            }
            return true;
        }

        /** True when {@code next} matches the retained vertex data byte-for-byte —
         * i.e. {@link #update} would not re-upload. Checked before update consumes it. */
        boolean unchanged(CapturedDraw next) {
            return next != null && next.sameGeometry(previous);
        }

        /** Same check against a scratch {@code (bytes, 0, len)} + element prefix —
         * no allocation when the geometry is identical. */
        boolean unchanged(int mode, int vertices, int stride, int[] elements, int elementCount,
                byte[] bytes, int len) {
            CapturedDraw p = previous;
            return p != null && p.mode() == mode && p.vertices() == vertices && p.stride() == stride
                    && p.elements().length == elementCount
                    && java.util.Arrays.mismatch(elements, 0, elementCount, p.elements(), 0, elementCount) == -1
                    && p.bytes().length == len
                    && java.util.Arrays.mismatch(bytes, 0, len, p.bytes(), 0, len) == -1;
        }

        void retire(FeedBuffer target) {
            if (previous != null) {
                target.begin(FeedBuffer.TAG_GL_LIST_RESET, 8).putInt(handle);
                previous = null;
            }
        }

        /** Retained content for diagnostics ({@link GuiStats} upload classification). */
        CapturedDraw previous() {
            return previous;
        }
    }

    private EntityCapture() {
    }

    static void attach(FeedBuffer target) {
        feed = target;
        EntityTextures.attach(target);
        EntityModels.attach(target);
        ItemModels.attach(target);
        TerrainSamplingCapture.attach(target);
        ShadowCapture.attach(target);
    }

    /** Called once per client tick: the next rendered frame's entity pass is recorded. */
    public static void arm() {
        rvArms++;
        com.rustvulkan.gl.GlStream.beginFrame();
        JavaModelCapture.resetFrame();
        ShadowCapture.clearScope();
        armed = true;
    }

    public static void beginEntityPass() {
        inEntityPass = true;
        ensureFrameOpen();
        GuiCapture.open(GuiCapture.Scope.ENTITIES);
    }

    /** Arms frame recording without entering the entity pass: emits the TAG_FRAME
     * + camera marker so draws captured before {@code renderEntities} (the
     * damaged-block overlay) have a frame to land in. */
    public static void ensureFrameOpen() {
        if (recording || !armed || feed == null || !NativeRender.ready()) {
            return;
        }
        if (NativeRender.backlogged()) {
            // Rust isn't draining (window drag/resize): skip this frame whole.
            // Its draws run vanilla GL unsuppressed; nothing is lost mid-stream.
            armed = false;
            skippedFrames++;
            return;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (CameraCapture.current() != null && mc.getRenderViewEntity() != null) {
            recording = true;
            armed = false;
            rvBegins++;
            frameMarker();
        } else if (mc.world == null || mc.getRenderViewEntity() == null) {
            // Menus, or mid-respawn before the view entity exists: emit a
            // default-camera frame so GUI draws still land.
            recording = true;
            armed = false;
            rvBegins++;
            feed.begin(FeedBuffer.TAG_FRAME, 104).putInt(frames).putInt(0).putInt(0)
                    .putLongs(new long[] {0, 0, 0});
            for (int i = 0; i < 16; i++) {
                feed.putInt(Float.floatToRawIntBits(i % 5 == 0 ? 1.0f : 0.0f));
            }
        } else {
            // In-world with no captured camera — finish() failed this tick
            // (non-affine matrix, bad fov, null transform). A zero camera
            // would misplace every entity, so skip the frame instead.
            armed = false;
            skippedFrames++;
        }
    }

    public static void endEntityPass() {
        inEntityPass = false;
        nativeEntity = false;
        outlining = false;
        GuiCapture.close();
    }

    // --- Entity-outline pass (glowing entities): between setRenderOutlines(true)
    // and setRenderOutlines(false) inside renderEntities, vanilla replays the
    // glowing set into its own framebuffer; those draws emit like a normal
    // entity-pass draw plus an OUTLINE state bit so Rust routes them into the
    // silhouette mask instead of the scene.

    private static boolean outlining;

    public static void outline(boolean on) {
        outlining = on;
    }

    static boolean outlining() {
        return outlining;
    }

    /** The attached feed (null before the native renderer is up). */
    static FeedBuffer feed() {
        return feed;
    }

    static boolean recording() {
        return recording && inEntityPass;
    }

    /** A frame's records are open (TAG_FRAME sent, TAG_FRAME_END not yet): GUI draws
     * captured in this window are kept by the native pending lists. */
    static boolean frameOpen() {
        return recording;
    }

    /** Shared scratch for {@link #snapshotInto}: callers read the snap* fields
     * immediately; the next snapshotInto overwrites them. Keeps the hot GUI path
     * allocation-free — thousands of draws per frame no longer churn byte[]/int[]. */
    static byte[] SNAP = new byte[1 << 18];
    static int[] SNAP_ELEMENTS = new int[64];
    static int snapLen, snapMode, snapVertices, snapStride, snapElementCount;

    /** Same validation as {@link #snapshot} but fills the shared scratch rather
     * than allocating. */
    static boolean snapshotInto(BufferBuilder buffer) {
        if (!snapshotHead(buffer)) {
            return false;
        }
        if (snapLen > SNAP.length) {
            SNAP = new byte[Math.max(snapLen, SNAP.length * 2)];
        }
        snapshotBytes(buffer, SNAP, 0);
        return true;
    }

    /** Header half of {@link #snapshotInto}: validates the draw and fills the
     * snap* fields + element map without copying vertex bytes. Pair with
     * {@link #snapshotBytes} to write the data at a caller-chosen offset. */
    static boolean snapshotHead(BufferBuilder buffer) {
        VertexFormat format = buffer.getVertexFormat();
        if (feed == null || format == null || buffer.getVertexCount() <= 0) {
            return false;
        }
        int n = format.getElementCount();
        if (4 * n > SNAP_ELEMENTS.length) {
            SNAP_ELEMENTS = new int[4 * n];
        }
        for (int i = 0; i < n; i++) {
            net.minecraft.client.renderer.vertex.VertexFormatElement e = format.getElement(i);
            SNAP_ELEMENTS[4 * i] = e.getUsage().ordinal() + e.getIndex() * 256;
            SNAP_ELEMENTS[4 * i + 1] = e.getType().ordinal();
            SNAP_ELEMENTS[4 * i + 2] = e.getElementCount();
            SNAP_ELEMENTS[4 * i + 3] = format.getOffset(i);
        }
        snapLen = buffer.getVertexCount() * format.getSize();
        snapMode = buffer.getDrawMode();
        snapVertices = buffer.getVertexCount();
        snapStride = format.getSize();
        snapElementCount = 4 * n;
        return true;
    }

    /** Data half of {@link #snapshotHead}: copies the vertex bytes into
     * {@code dst[offset..offset+snapLen)} — caller guarantees capacity. */
    static void snapshotBytes(BufferBuilder buffer, byte[] dst, int offset) {
        java.nio.ByteBuffer src = buffer.getByteBuffer().duplicate();
        src.position(0);
        src.get(dst, offset, snapLen);
    }

    /** Copies a BufferBuilder's vertex bytes + element map into a CapturedDraw, or
     * null when the format/buffer can't be represented. Shared by display-list
     * compilation and GUI capture. */
    static CapturedDraw snapshot(BufferBuilder buffer) {
        VertexFormat format = buffer.getVertexFormat();
        if (feed == null || format == null || buffer.getVertexCount() <= 0) {
            return null;
        }
        int bytes = buffer.getVertexCount() * format.getSize();
        byte[] data = new byte[bytes];
        java.nio.ByteBuffer src = buffer.getByteBuffer().duplicate();
        src.position(0);
        src.get(data, 0, bytes);
        int n = format.getElementCount();
        int[] elements = new int[4 * n];
        for (int i = 0; i < n; i++) {
            net.minecraft.client.renderer.vertex.VertexFormatElement e = format.getElement(i);
            elements[4 * i] = e.getUsage().ordinal() + e.getIndex() * 256;
            elements[4 * i + 1] = e.getType().ordinal();
            elements[4 * i + 2] = e.getElementCount();
            elements[4 * i + 3] = format.getOffset(i);
        }
        return new CapturedDraw(buffer.getDrawMode(), buffer.getVertexCount(), format.getSize(), elements, data);
    }

    static void suppressNativeEntity() {
        nativeEntity = true;
    }

    static boolean nativeEntitySuppressed() {
        return nativeEntity;
    }

    static void restoreNativeEntity(boolean previous) {
        nativeEntity = previous;
    }

    public static void beginCompile(int list) {
        if (feed == null) {
            return;
        }
        compilingList = list;
        LISTS.put(list, new ArrayList<>());
        SENT_LISTS.remove(list);
        GuiCapture.syncElide();
    }

    /** A GlStateManager display list is compiling: its GL calls must reach the
     * driver even inside a masked scope, or the list compiles empty. */
    static boolean compiling() {
        return compilingList != 0;
    }

    static boolean validFireShape(float width, float height, float bottomOffset) {
        if (!Float.isFinite(width) || width <= 0 || width > 1024 || !Float.isFinite(height) || height <= 0 || height > 1024
                || !Float.isFinite(bottomOffset) || Math.abs(bottomOffset) > 1024) {
            return false;
        }
        float remaining = height / (width * 1.4F);
        for (int i = 0; i < 128; i++) {
            remaining -= 0.45F;
            if (remaining <= 0) {
                return true;
            }
        }
        return false;
    }

    static void nativeFire(int entity, double x, double y, double z, float width, float height,
            float bottomOffset, float viewYaw, int light) {
        if (!validFireShape(width, height, bottomOffset) || !Float.isFinite(viewYaw)
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Invalid entity fire state");
        }
        feed.begin(FeedBuffer.TAG_ENTITY_FIRE, 56).putInt(entity)
                .putLongs(new long[] {Double.doubleToRawLongBits(x), Double.doubleToRawLongBits(y), Double.doubleToRawLongBits(z)});
        for (float value : new float[] {width, height, bottomOffset, viewYaw, light & 65535, light >>> 16}) {
            feed.putInt(Float.floatToRawIntBits(value));
        }
    }

    /** Native nameplate (tag 61): one record per same-material glyph run —
     * §-coloured segments, unicode font pages and the see-through pass all
     * arrive as their own records in draw order. The billboard root is the
     * label's accumulated scope matrix; Rust expands the glyphs with the
     * shared FontMetrics and synthesizes the plate from {@code bgHalfWidth}. */
    static void nativeNameplate(int entity, double x, double y, double z, float[] root,
            int texture, int sampler, int light, int flags, int depth, int[] blend,
            int alphaFunc, float alphaRef, float[] blendColor, float bgWidth, int[] glyphs) {
        if (root == null || glyphs == null || glyphs.length == 0 || glyphs.length % 4 != 0) {
            return;
        }
        feed.begin(FeedBuffer.TAG_NAMEPLATE, 184 + 4L * glyphs.length).putInt(entity)
                .putLongs(new long[] {Double.doubleToRawLongBits(x), Double.doubleToRawLongBits(y),
                        Double.doubleToRawLongBits(z)});
        for (float value : root) {
            feed.putInt(Float.floatToRawIntBits(value));
        }
        feed.putInt(texture).putInt(sampler)
                .putInt(Float.floatToRawIntBits(light & 65535))
                .putInt(Float.floatToRawIntBits(light >>> 16))
                .putInt(flags).putInt(depth).putInts(blend, 6).putInt(alphaFunc)
                .putInt(Float.floatToRawIntBits(alphaRef));
        for (float value : blendColor) {
            feed.putInt(Float.floatToRawIntBits(value));
        }
        feed.putInt(0).putInt(0);
        feed.putInt(Float.floatToRawIntBits(bgWidth));
        feed.putInt(glyphs.length / 4);
        for (int word : glyphs) {
            feed.putInt(word);
        }
    }

    /** Native leash (tag 62): vanilla {@code RenderLiving.renderLeash} resolves
     * the two attach points and the entity's lightmap; Rust tessellates both
     * catenary strips — no per-frame BufferBuilder on the Java side. */
    static void nativeLeash(int entity, double hx, double hy, double hz,
            double nx, double ny, double nz, int light, int flags) {
        if (!Double.isFinite(hx) || !Double.isFinite(hy) || !Double.isFinite(hz)
                || !Double.isFinite(nx) || !Double.isFinite(ny) || !Double.isFinite(nz)) {
            return;
        }
        feed.begin(FeedBuffer.TAG_LEASH, 68).putInt(entity)
                .putLongs(new long[] {Double.doubleToRawLongBits(hx), Double.doubleToRawLongBits(hy),
                        Double.doubleToRawLongBits(hz), Double.doubleToRawLongBits(nx),
                        Double.doubleToRawLongBits(ny), Double.doubleToRawLongBits(nz)})
                .putInt(Float.floatToRawIntBits(light & 65535))
                .putInt(Float.floatToRawIntBits(light >>> 16))
                .putInt(flags);
    }

    /** Crosshair block selection box (tag 43): the same guard and expanded AABB as
     * {@code RenderGlobal.drawSelectionBox}, sent world-space; Rust renders it as
     * a line box inside the entity pass (before translucency), 1px instead of
     * vanilla's glLineWidth(2). Absent records clear the box, like fire/leash. */
    public static void selectionBox(net.minecraft.world.World world,
            net.minecraft.util.math.RayTraceResult hit, int execute) {
        if (feed == null || !frameOpen() || execute != 0 || hit == null
                || hit.typeOfHit != net.minecraft.util.math.RayTraceResult.Type.BLOCK) {
            return;
        }
        net.minecraft.util.math.BlockPos pos = hit.getBlockPos();
        net.minecraft.block.state.IBlockState state = world.getBlockState(pos);
        if (state.getMaterial() == net.minecraft.block.material.Material.AIR
                || !world.getWorldBorder().contains(pos)) {
            return;
        }
        net.minecraft.util.math.AxisAlignedBB box = state.getSelectedBoundingBox(world, pos).grow(0.002);
        JavaSelection.capture(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        feed.begin(FeedBuffer.TAG_SELECTION_BOX, 52).putLongs(new long[] {
                Double.doubleToRawLongBits(box.minX), Double.doubleToRawLongBits(box.minY),
                Double.doubleToRawLongBits(box.minZ), Double.doubleToRawLongBits(box.maxX),
                Double.doubleToRawLongBits(box.maxY), Double.doubleToRawLongBits(box.maxZ)});
    }

    /** Vanilla rain/snow (tag 44): resolves {@code EntityRenderer.renderRainSnow}'s
     * per-column inputs — precipitation class, top height and combined light — and
     * emits the grid for the native renderer, which regenerates the quads itself.
     * Returns false when a Forge {@code IRenderHandler} weather renderer is installed
     * (or the feed is unavailable) so the caller keeps the generic capture scope. */
    /** Whether vanilla's precipitation pass is redundant once {@link #weather} went
     * native: Rust draws vanilla rain/snow from the tag-44 record, so the vanilla
     * quads would only be built and masked. Providers with their own weather
     * renderer keep the captured fallback. */
    public static boolean vanillaWeatherRedundant() {
        return VanillaOff.enabled("weather") && feed != null && frameOpen()
                && net.minecraft.client.Minecraft.getMinecraft().world != null
                && net.minecraft.client.Minecraft.getMinecraft().world.provider.getWeatherRenderer() == null;
    }

    public static boolean weather(float partialTicks) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        net.minecraft.world.World world = mc.world;
        net.minecraft.entity.Entity view = mc.getRenderViewEntity();
        if (world == null || view == null) {
            return true;
        }
        if (world.provider.getWeatherRenderer() != null) {
            return false;
        }
        float strength = world.getRainStrength(partialTicks);
        if (strength <= 0.0F || feed == null || !frameOpen()) {
            return true;
        }
        // Vanilla centres the grid on the current entity position and samples the
        // light at max(topY, interpolated camera Y).
        int camX = net.minecraft.util.math.MathHelper.floor(view.posX);
        int camY = net.minecraft.util.math.MathHelper.floor(view.posY);
        int camZ = net.minecraft.util.math.MathHelper.floor(view.posZ);
        int lightY = net.minecraft.util.math.MathHelper.floor(
                view.lastTickPosY + (view.posY - view.lastTickPosY) * partialTicks);
        int radius = mc.gameSettings.fancyGraphics ? 10 : 5;
        int[] columns = weatherColumns(world, camX, camY, camZ, lightY, radius);
        JavaWeather.capture(strength, partialTicks,
                ((com.rustvulkan.mixin.EntityRendererAccessor) mc.entityRenderer).getRvRendererUpdateCount(),
                radius, camX, camY, camZ, view.posX, view.posZ, columns);
        feed.begin(FeedBuffer.TAG_WEATHER, 52L + 4L * columns.length)
                .putInt(Float.floatToRawIntBits(strength)).putInt(Float.floatToRawIntBits(partialTicks))
                .putInt(((com.rustvulkan.mixin.EntityRendererAccessor) mc.entityRenderer).getRvRendererUpdateCount())
                .putInt(radius).putInt(camX).putInt(camY).putInt(camZ)
                .putLongs(new long[] {Double.doubleToRawLongBits(view.posX), Double.doubleToRawLongBits(view.posZ)})
                .putInt(columns.length).putInts(columns, columns.length);
        return true;
    }

    /** Last weather grid and what it was computed for: the columns only change with the
     * camera block, the light sample height, the radius, or a world tick. */
    private static int[] weatherColumns = new int[0];
    private static long weatherKey = Long.MIN_VALUE;
    private static net.minecraft.world.World weatherWorld;

    private static int[] weatherColumns(net.minecraft.world.World world, int camX, int camY, int camZ, int lightY, int radius) {
        long key = (((long) camX * 31 + camY) * 31 + camZ) * 31 + lightY;
        key = key * 31 + radius;
        key = key * 31 + world.getTotalWorldTime();
        if (key == weatherKey && world == weatherWorld) {
            return weatherColumns;
        }
        int span = radius * 2 + 1;
        int[] columns = new int[span * span];
        net.minecraft.util.math.BlockPos.MutableBlockPos pos = new net.minecraft.util.math.BlockPos.MutableBlockPos();
        int index = 0;
        for (int z = camZ - radius; z <= camZ + radius; z++) {
            for (int x = camX - radius; x <= camX + radius; x++, index++) {
                pos.setPos(x, 0, z);
                net.minecraft.world.biome.Biome biome = world.getBiome(pos);
                if (!biome.canRain() && !biome.getEnableSnow()) {
                    continue;
                }
                int top = world.getPrecipitationHeight(pos).getY();
                pos.setPos(x, Math.max(camY - radius, top), z);
                if (Math.max(camY + radius, top) == Math.max(camY - radius, top)) {
                    continue;
                }
                int cls = world.getBiomeProvider()
                        .getTemperatureAtHeight(biome.getTemperature(pos), top) >= 0.15F ? 1 : 2;
                pos.setPos(x, Math.max(top, lightY), z);
                int combined = world.getCombinedLight(pos, 0);
                columns[index] = cls | (Math.max(0, Math.min(top, 1023)) << 2)
                        | ((combined >>> 16 & 0xFF) << 12) | ((combined & 0xFF) << 20);
            }
        }
        weatherColumns = columns;
        weatherKey = key;
        weatherWorld = world;
        return columns;
    }

    public static void endCompile() {
        compilingList = 0;
        compiledLists++;
        GuiCapture.syncElide();
    }

    public static void deleteLists(int first, int count) {
        long end = Integer.toUnsignedLong(first) + Math.max(count, 0);
        // Snapshot: feed.begin can synchronously recover a full ring and reset
        // the list maps mid-iteration.
        for (Integer list : new java.util.ArrayList<>(LISTS.keySet())) {
            long id = Integer.toUnsignedLong(list);
            if (id < Integer.toUnsignedLong(first) || id >= end) {
                continue;
            }
            if (SENT_LISTS.remove(list) && feed != null) {
                feed.begin(FeedBuffer.TAG_GL_LIST_RESET, 8).putInt(wireList(list));
            }
            WIRE_LISTS.remove(list);
            LISTS.remove(list);
        }
    }

    /** Retained meshes for {@code VertexBuffer} users (mods that draw VBOs
     * directly — e.g. BuildCraft's StaticMesh path — bypassing the tessellator
     * hooks entirely): bufferData captures the vertex bytes into a pending
     * def, and the first draw uploads it on a reserved native handle. After
     * that, draws emit the same dedup'd call records as display lists — the
     * fast path mirrors what the GL driver does with the real VBO. */
    private static final java.util.Map<Integer, DynamicMesh> VBOS = new java.util.HashMap<>();
    private record VboData(int vertices, int stride, int[] elements, byte[] bytes) {
    }
    private static final java.util.Map<Integer, VboData> VBO_DATA = new java.util.HashMap<>();

    public static void onVboUpload(int id, VertexFormat format, int count, java.nio.ByteBuffer data) {
        if (format == null || format.getElementCount() == 0 || format.getSize() <= 0
                || count <= 0) {
            return;
        }
        int bytes = data.remaining();
        int n = format.getElementCount();
        if (28 + 4 * n + bytes > 1 << 20) {
            // Def records are single records; an oversized VBO stays uncaptured
            // rather than aborting the ring.
            return;
        }
        int[] elements = new int[4 * n];
        for (int i = 0; i < n; i++) {
            net.minecraft.client.renderer.vertex.VertexFormatElement e = format.getElement(i);
            elements[4 * i] = e.getUsage().ordinal() + e.getIndex() * 256;
            elements[4 * i + 1] = e.getType().ordinal();
            elements[4 * i + 2] = e.getElementCount();
            elements[4 * i + 3] = format.getOffset(i);
        }
        byte[] copy = new byte[bytes];
        data.duplicate().get(copy);
        VBO_DATA.put(id, new VboData(count, format.getSize(), elements, copy));
        VBOS.computeIfAbsent(id, k -> new DynamicMesh(reserveMesh()));
        if (drawProbeOn()) {
            drawProbe("vbo-upload", id, -1, count, format.getSize(), elements, elements.length, -1);
        }
    }

    /** Captured scopes where world-space VBO/display-list draws are legal: the
     * entity pass plus the world-immediate scopes (RenderWorldLastEvent,
     * selection box, world border, weather fallback). Tessellator draws there
     * route through the GUI emit path; VBO/list draws emit entity call records —
     * the same world-space modelview convention applies. */
    public static boolean vboScope() {
        return inEntityPass || GuiCapture.worldImmediate();
    }

    /** A model display list is being compiled: its draws define the list. */
    static boolean compilingList() {
        return compilingList != 0;
    }

    /** The entity pass is running (both Forge passes of renderEntities). */
    static boolean inEntityPass() {
        return inEntityPass;
    }

    public static void onVboDraw(int id, int mode) {
        if (drawProbeOn()) {
            probeVbo++;
        }
        if (!vboScope() || nativeEntity || feed == null || compilingList != 0 || !recording) {
            if (drawProbeOn()) {
                probeDrops[inEntityPass ? 0 : 4]++;
            }
            return;
        }
        DynamicMesh mesh = VBOS.get(id);
        VboData d = VBO_DATA.get(id);
        if (mesh == null || d == null) {
            if (drawProbeOn()) {
                probeDrops[3]++;
            }
            return;
        }
        // Upload happens lazily on first draw and only again when the bytes or
        // mode actually change — DynamicMesh.update dedups, so steady-state
        // draws emit just the call record.
        mesh.update(feed, new CapturedDraw(mode, d.vertices(), d.stride(), d.elements(), d.bytes()));
        EntityTextures.Binding binding = EntityTextures.capture();
        if (drawProbeOn()) {
            drawProbe("vbo", id, mode, d.vertices(), d.stride(), d.elements(), d.elements().length,
                    binding.texture());
        }
        // Same lightmap stand-in as capturePass: the entity vertex has no uv1
        // slot, so vertex 0's per-vertex lightmap becomes the call brightness.
        writeCall(mesh.handle, binding,
                lightmapOverride(d.elements(), d.elements().length, d.bytes()));
    }

    public static void onVboDelete(int id) {
        VBO_DATA.remove(id);
        DynamicMesh mesh = VBOS.remove(id);
        if (mesh != null && feed != null) {
            mesh.retire(feed);
        }
    }

    static void reset() {
        JavaModelCapture.resetFrame();
        // Cached render windows name textures, meshes, model bodies and replay
        // bases whose sent state is being thrown away here. Replaying one before
        // the next real render would skip exactly the re-emission those referents
        // need, so the repeat cache must reset with the capture stream.
        EntityRepeat.clear();
        VBOS.clear();
        VBO_DATA.clear();
        SENT_LISTS.clear();
        PASS_MESHES.clear();
        CALL_SAME.clear();
        callOwner = 0;
        sentOwner = 0;
        EntityTextures.reset();
        EntityModels.reset();
        ItemModels.reset();
        NativeShadow.reset();
        ShadowCapture.reset();
        GuiCapture.reset();
        inEntityPass = false;
        recording = false;
        nativeEntity = false;
        armed = false;
    }

    /** {@code WorldVertexBufferUploader.draw} for a buffer that did not come
     * through {@code Tessellator.draw} (Forge's FastTESR batch, mods calling
     * the uploader themselves): the Java renderer draws those too. */
    public static void onUploaderDraw(BufferBuilder buffer) {
        if (inEntityPass && compilingList == 0 && buffer.getVertexFormat() != null && buffer.getVertexCount() > 0) {
            JavaWorldMesh.tessellator(buffer);
        }
    }

    /** Called at the head of {@code Tessellator.draw}. */
    public static void onDraw(BufferBuilder buffer) {
        if (compilingList != 0) {
            // Box geometry for a model part; recorded once per list and sent to Rust.
            CapturedDraw draw = snapshot(buffer);
            if (draw != null) {
                LISTS.get(compilingList).add(draw);
            }
            return;
        }
        ShadowCapture.onDraw(buffer); // clears pending suppression even outside the pass
        if (!inEntityPass) {
            if (drawProbeOn()) {
                probeOutOfPass++;
            }
            return;
        }
        VertexFormat format = buffer.getVertexFormat();
        // Empty draws (a BufferBuilder drawn with no vertices) are a no-op —
        // reject before they consume a PASS_MESHES slot, or a flickering empty
        // draw would re-slot every real draw after it and churn mesh re-uploads.
        if (format == null || format.getElementCount() == 0 || buffer.getVertexCount() <= 0) {
            return;
        }
        frameDraws++;
        frameVertices += buffer.getVertexCount();
        // The Java renderer draws it from the vertices themselves.
        JavaWorldMesh.tessellator(buffer);
        if (!recording || nativeEntity || ShadowCapture.scoped() || GuiCapture.fboBlit()
                || GuiCapture.offscreen()) {
            if (drawProbeOn()) {
                probeDrops[!recording ? 0 : nativeEntity ? 1 : ShadowCapture.scoped() ? 2
                        : GuiCapture.fboBlit() ? 3 : 4]++;
            }
            return;
        }
        int slot = passDraws++;
        while (PASS_MESHES.size() <= slot) {
            PASS_MESHES.add(new DynamicMesh(reserveMesh()));
        }
        if (!capturePass(PASS_MESHES.get(slot), buffer) && drawProbeOn()) {
            probeDrops[5]++;
        }
    }

    /** Per-frame drop counters for {@link #drawProbeOn()}: recording-off, nativeEntity,
     * shadow scope, fboBlit/no-mesh, offscreen-FBO/out-of-pass, capturePass-fail. */
    private static final int[] probeDrops = new int[6];
    /** Fail reasons inside {@link #capturePassImpl}: base-guard, shader program
     * bound, snapshot reject, mesh-update fail. */
    private static final int[] probeFailWhy = new int[4];
    private static int probeVbo;
    private static int probeOutOfPass;

    /** Publishes a compiled list's definition once and returns its wire handle, or -1
     * when the list was never captured (compiled before the feed attached). Shared by
     * the entity draw path and GUI-scope list calls (first-person hand overlays). */
    /** The compiled geometry retained for a display list, or null when the list
     * was never captured — the Java renderer's mesh floor draws these directly. */
    static List<CapturedDraw> listGeometry(int list) {
        return LISTS.get(list);
    }

    static int ensureListSent(int list) {
        if (feed == null) {
            return -1;
        }
        List<CapturedDraw> geometry = LISTS.get(list);
        if (geometry == null) {
            return -1;
        }
        int wire = wireList(list);
        if (SENT_LISTS.add(list)) {
            feed.begin(FeedBuffer.TAG_GL_LIST_RESET, 8).putInt(wire);
            geometry.forEach(draw -> draw.write(list));
        }
        return wire;
    }

    /** Called at the head of {@code GlStateManager.callList}. */
    public static void onCallList(int list) {
        long start = CaptureTimer.start();
        try {
            onCallListImpl(list);
        } finally {
            CaptureTimer.entity(start);
        }
    }

    private static void onCallListImpl(int list) {
        if (!vboScope() || nativeEntity || feed == null || compilingList != 0) {
            return;
        }
        frameListCalls++;
        if (!recording) {
            return;
        }
        int wire = ensureListSent(list);
        if (wire < 0) {
            return;
        }
        com.rustvulkan.gl.GlStream.replayList(list);
        writeCall(wire, EntityTextures.capture());
    }

    /** Pure snapshot of a {@code POSITION_TEX_COLOR} BufferBuilder (float3 position,
     * float2 UV0, ubyte4 color; padding allowed). GL_CURRENT_NORMAL is appended as a
     * normal3 float attribute because the shadow format has no normal array. Returns
     * null for unsupported formats/modes, nonfinite data or oversized records — the
     * caller keeps the vanilla draw in that case. No position/limit mutation. */
    static CapturedDraw captureGeometry(BufferBuilder buffer, float[] currentNormal) {
        VertexFormat format = buffer.getVertexFormat();
        int count = buffer.getVertexCount();
        int mode = buffer.getDrawMode();
        if (format == null || count <= 0 || currentNormal == null || currentNormal.length < 3
                || !(mode == 7 && count % 4 == 0 || mode == 4 && count % 3 == 0)) {
            return null;
        }
        int posOff = -1, uvOff = -1, colorOff = -1;
        for (int i = 0; i < format.getElementCount(); i++) {
            net.minecraft.client.renderer.vertex.VertexFormatElement e = format.getElement(i);
            int usage = e.getUsage().ordinal();
            int type = e.getType().ordinal();
            if (usage == 4) {
                continue; // padding is allowed
            }
            // EnumType ordinals: FLOAT=0, UBYTE=1 (see the compiled-list capture).
            if (usage == 0 && type == 0 && e.getElementCount() == 3 && posOff < 0) {
                posOff = format.getOffset(i);
            } else if (usage == 3 && e.getIndex() == 0 && type == 0 && e.getElementCount() == 2 && uvOff < 0) {
                uvOff = format.getOffset(i);
            } else if (usage == 2 && type == 1 && e.getElementCount() == 4 && colorOff < 0) {
                colorOff = format.getOffset(i);
            } else {
                return null;
            }
        }
        int stride = format.getSize();
        if (posOff < 0 || uvOff < 0 || colorOff < 0 || stride <= 0
                || (long) posOff + 12 > stride || (long) uvOff + 8 > stride || (long) colorOff + 4 > stride) {
            return null;
        }
        for (int i = 0; i < 3; i++) {
            if (!Float.isFinite(currentNormal[i])) {
                return null;
            }
        }
        long newStride = (long) stride + 12;
        long total = (long) count * newStride;
        long source = (long) count * stride;
        if (total > 1 << 20 || source > buffer.getByteBuffer().limit()) {
            return null;
        }
        // GL vertex data is little-endian; the appended normal matches it exactly.
        java.nio.ByteBuffer src = buffer.getByteBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        byte[] data = new byte[(int) total];
        java.nio.ByteBuffer out = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int v = 0; v < count; v++) {
            int base = v * stride;
            for (int i = 0; i < 3; i++) {
                if (!Float.isFinite(src.getFloat(base + posOff + 4 * i))) {
                    return null;
                }
            }
            for (int i = 0; i < 2; i++) {
                if (!Float.isFinite(src.getFloat(base + uvOff + 4 * i))) {
                    return null;
                }
            }
            src.position(base);
            src.get(data, (int) (v * newStride), stride);
            out.position((int) (v * newStride + stride));
            out.putFloat(currentNormal[0]).putFloat(currentNormal[1]).putFloat(currentNormal[2]);
        }
        int[] elements = new int[16];
        elements[0] = 0; elements[1] = 0; elements[2] = 3; elements[3] = posOff;
        elements[4] = 3; elements[5] = 0; elements[6] = 2; elements[7] = uvOff;
        elements[8] = 2; elements[9] = 1; elements[10] = 4; elements[11] = colorOff;
        elements[12] = 1; elements[13] = 0; elements[14] = 3; elements[15] = stride;
        return new CapturedDraw(mode, count, (int) newStride, elements, data);
    }

    /** Dynamic-geometry capture for a supported draw (shadow quad): fixed-function only,
     * identity texture matrix on the default unit, real texture bound. Emits the
     * geometry update and the call record; true only after both completed. */
    static boolean captureDynamic(DynamicMesh mesh, BufferBuilder buffer) {
        long start = CaptureTimer.start();
        try {
            return captureDynamicImpl(mesh, buffer);
        } finally {
            CaptureTimer.entity(start);
        }
    }

    private static boolean captureDynamicImpl(DynamicMesh mesh, BufferBuilder buffer) {
        if (!recording() || compilingList != 0 || feed == null || mesh == null || buffer == null) {
            return false;
        }
        if (com.rustvulkan.gl.GlState.program() != 0
                || (com.rustvulkan.gl.GlState.state()[0] & (1 << 14)) != 0) {
            return false;
        }
        CapturedDraw next = captureGeometry(buffer, GuiCapture.imNormalValues());
        if (next == null) {
            return false;
        }
        EntityTextures.Binding binding = EntityTextures.capture();
        if (binding.texture() <= 0) {
            return false;
        }
        if (!mesh.update(feed, next)) {
            return false;
        }
        writeCall(mesh.handle, binding);
        return true;
    }

    /** Generic entity-pass draw emission (items, particles, TESRs, damaged blocks):
     * fixed-function only with an identity texture matrix on the default unit —
     * the call record carries no texture transform. Unlike the shadow path the
     * vertex format is unrestricted: {@link #snapshot} keeps real elements. */
    static boolean capturePass(DynamicMesh mesh, BufferBuilder buffer) {
        long start = CaptureTimer.start();
        try {
            return capturePassImpl(mesh, buffer);
        } finally {
            CaptureTimer.entity(start);
        }
    }

    private static boolean capturePassImpl(DynamicMesh mesh, BufferBuilder buffer) {
        if (!recording() || compilingList != 0 || feed == null || mesh == null || buffer == null) {
            probeFailWhy[0]++;
            return false;
        }
        if (com.rustvulkan.gl.GlState.program() != 0) {
            probeFailWhy[1]++;
            return false;
        }
        if (!snapshotInto(buffer)) {
            probeFailWhy[2]++;
            return false;
        }
        EntityTextures.Binding binding = EntityTextures.capture();
        // Texture 0 is legal here: untextured entity-pass draws (the
        // lightning bolt, debug hitboxes) bind the native white fallback —
        // the shader's textured flag (lm.z) stays 0 so the vertex colour
        // reaches the lightmap multiply like GL's disabled unit-0 stage.
        // Scratch compare first — the retained copy allocates only on a real
        // geometry change (particles/items rebuild vertices each frame, but
        // unchanged draws allocate nothing at all).
        if (!mesh.unchanged(snapMode, snapVertices, snapStride, SNAP_ELEMENTS,
                snapElementCount, SNAP, snapLen)
                && !mesh.update(feed, new CapturedDraw(snapMode, snapVertices, snapStride,
                        java.util.Arrays.copyOf(SNAP_ELEMENTS, snapElementCount),
                        java.util.Arrays.copyOf(SNAP, snapLen)))) {
            probeFailWhy[3]++;
            return false;
        }
        if (drawProbeOn()) {
            drawProbe("pass", mesh.handle, snapMode, snapVertices, snapStride, SNAP_ELEMENTS,
                    snapElementCount, binding.texture());
        }
        writeCall(mesh.handle, binding, lightmapOverride(SNAP_ELEMENTS, snapElementCount, SNAP));
        return true;
    }

    /** Per-vertex lightmap (uv index 1, wire usage 259) is not modeled in the entity
     * vertex, so the call's brightness must stand in for it. {@code lastBrightness}
     * is a stale global for attribute-driven draws — e.g. the damaged-block overlay,
     * which lit correctly only through its uv2 array. Read vertex 0's uv2 as the
     * override; uniform per-face light makes this visually exact for the crack. */
    private static float[] lightmapOverride(CapturedDraw draw) {
        return lightmapOverride(draw.elements(), draw.elements().length, draw.bytes());
    }

    private static float[] lightmapOverride(int[] elements, int elementCount, byte[] data) {
        for (int i = 0; i < elementCount; i += 4) {
            if (elements[i] != 259) {
                continue;
            }
            int offset = elements[i + 3];
            int type = elements[i + 1];
            java.nio.ByteBuffer bytes = java.nio.ByteBuffer.wrap(data)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            return switch (type) {
                // SHORT lightmap ints (BLOCK format) and float/ushort variants.
                case 4 -> new float[] {bytes.getShort(offset), bytes.getShort(offset + 2)};
                case 3 -> new float[] {bytes.getShort(offset) & 0xffff, bytes.getShort(offset + 2) & 0xffff};
                case 0 -> new float[] {bytes.getFloat(offset), bytes.getFloat(offset + 4)};
                default -> null;
            };
        }
        return null;
    }

    static void writeCall(int wireHandle, EntityTextures.Binding texture) {
        writeCall(wireHandle, texture, null);
    }

    /** Per-wire probe for call dedup: modelview, colour, brightness and binding —
     * the fields that actually vary between frames for one call. A hit replays
     * the last full record (an 8-byte `TAG_LIST_CALL_SAME`), skipping the
     * ~30-query draw-state capture. Moving entities' modelviews differ so they
     * miss and take the full path; a stale record is only possible if a call
     * changes draw state while keeping all of these equal. */
    private static final int[] CALL_PROBE = new int[128];
    /** Front + back stencil state queried only when GL_STENCIL_TEST is on:
     * func/ref/mask/write_mask/fail/zfail/zpass, then the same for BACK. */
    private static final int[] STENCIL_PARAMS = {
            org.lwjgl.opengl.GL11.GL_STENCIL_FUNC, org.lwjgl.opengl.GL11.GL_STENCIL_REF,
            org.lwjgl.opengl.GL11.GL_STENCIL_VALUE_MASK, org.lwjgl.opengl.GL11.GL_STENCIL_WRITEMASK,
            org.lwjgl.opengl.GL11.GL_STENCIL_FAIL, org.lwjgl.opengl.GL11.GL_STENCIL_PASS_DEPTH_FAIL,
            org.lwjgl.opengl.GL11.GL_STENCIL_PASS_DEPTH_PASS,
            org.lwjgl.opengl.GL20.GL_STENCIL_BACK_FUNC, org.lwjgl.opengl.GL20.GL_STENCIL_BACK_REF,
            org.lwjgl.opengl.GL20.GL_STENCIL_BACK_VALUE_MASK, org.lwjgl.opengl.GL20.GL_STENCIL_BACK_WRITEMASK,
            org.lwjgl.opengl.GL20.GL_STENCIL_BACK_FAIL, org.lwjgl.opengl.GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL,
            org.lwjgl.opengl.GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS,
    };
    private static final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<int[]> CALL_SAME =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    /** Bound on cached replay bases (entities x parts); past it both sides start over. */
    private static final int MAX_CALL_SAME = 1 << 16;
    /** Entity whose list calls are being captured (0 = none), and the owner last
     * announced on the wire this frame (Rust resets it to 0 at frame begin). */
    private static int callOwner;
    private static int sentOwner;

    /** {@code RenderManager.renderEntityStatic}: the following calls belong to {@code entity}. */
    public static void callOwner(int entity) {
        callOwner = entity;
    }

    /** The owner the wire believes current — mirrors the last emitted
     * TAG_CALL_OWNER. EntityRepeat reads and restores it around a splice so
     * the tracker stays in sync with the stream. */
    static int sentOwnerNow() {
        return sentOwner;
    }

    static void syncSentOwner(int owner) {
        sentOwner = owner;
    }

    /** A spliced full list call rebases Rust's per-(owner,list) replay state —
     * drop the matching probe so the next real write emits a full record
     * rather than a SAME that would bind to the spliced base. */
    static void dropCallBase(long callKey) {
        CALL_SAME.remove(callKey);
    }

    private static int callProbe(EntityTextures.Binding texture, float lx, float ly, boolean scissor,
            boolean stencil, int envMode, int envCombine, boolean envTint, int lmUnit) {
        int n = 0;
        float[] mv = com.rustvulkan.gl.GlState.modelview();
        for (int i = 0; i < 16; i++) {
            CALL_PROBE[n++] = Float.floatToRawIntBits(mv[i]);
        }
        float[] color = GuiCapture.imColorValues();
        for (int i = 0; i < 4; i++) {
            CALL_PROBE[n++] = Float.floatToRawIntBits(color[i]);
        }
        CALL_PROBE[n++] = Float.floatToRawIntBits(lx);
        CALL_PROBE[n++] = Float.floatToRawIntBits(ly);
        CALL_PROBE[n++] = texture.texture();
        CALL_PROBE[n++] = texture.sampler();
        CALL_PROBE[n++] = org.lwjgl.opengl.GL13.GL_TEXTURE0
                + com.rustvulkan.gl.GlState.activeUnit();
        float[] texMatrix = com.rustvulkan.gl.GlState
                .textureMatrix(com.rustvulkan.gl.GlState.activeUnit());
        for (int i = 0; i < 16; i++) {
            CALL_PROBE[n++] = Float.floatToRawIntBits(texMatrix[i]);
        }
        CALL_PROBE[n++] = scissor ? 1 : 0;
        for (int i = 0; i < 4; i++) {
            CALL_PROBE[n++] = scissor ? com.rustvulkan.gl.GlState.scissorBox()[i] : 0;
        }
        CALL_PROBE[n++] = stencil ? 1 : 0;
        for (int i = 0; i < STENCIL_PARAMS.length; i++) {
            CALL_PROBE[n++] = stencil ? com.rustvulkan.gl.GlState.stencil()[i] : 0;
        }
        CALL_PROBE[n++] = envMode;
        CALL_PROBE[n++] = envCombine;
        for (int i = 0; i < 4; i++) {
            CALL_PROBE[n++] = envTint
                    ? Float.floatToRawIntBits(com.rustvulkan.gl.GlState.texEnvColor(lmUnit)[i])
                    : 0;
        }
        return n;
    }

    /** The 160-byte call record: modelview, current color, brightness and draw state
     * for one retained mesh under `wireHandle`. */
    private static int outlineLogged = -1;

    static void writeCall(int wireHandle, EntityTextures.Binding texture, float[] lightmap) {
        if (STATS && outlining && outlineLogged != wireHandle) {
            outlineLogged = wireHandle;
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            StringBuilder via = new StringBuilder();
            for (StackTraceElement frame : stack) {
                String cls = frame.getClassName();
                if (!cls.startsWith("java.lang.Thread") && !cls.startsWith("com.rustvulkan.")) {
                    via.append(frame.getClassName()).append('.').append(frame.getMethodName()).append(" <- ");
                }
            }
            RustVulkanMod.LOGGER.info("outline call wire={} texture={} inPass={} via {}",
                    wireHandle, texture.texture(), inEntityPass, via);
        }
        float lx = lightmap != null ? lightmap[0]
                : net.minecraft.client.renderer.OpenGlHelper.lastBrightnessX;
        float ly = lightmap != null ? lightmap[1]
                : net.minecraft.client.renderer.OpenGlHelper.lastBrightnessY;
        float[] texMatrix = com.rustvulkan.gl.GlState
                .textureMatrix(com.rustvulkan.gl.GlState.activeUnit());
        boolean identity = true;
        for (int i = 0; i < 16; i++) {
            if (texMatrix[i] != (i % 5 == 0 ? 1.0f : 0.0f)) {
                identity = false;
                break;
            }
        }
        boolean scissor = com.rustvulkan.gl.GlState.scissorTest();
        boolean stencil = com.rustvulkan.gl.GlState.stencilTest();
        // Unit-1 (lightmap) texture env: hurt/death/team tint replaces the lightmap
        // MODULATE with INTERPOLATE(constant, previous, constant) — the env colour
        // becomes the record's overlay. Vanilla's unit 2 then MODULATEs the result
        // by the texture bound on the lightmap unit, so the shader still applies it.
        int lmUnit = net.minecraft.client.renderer.OpenGlHelper.lightmapTexUnit
                - org.lwjgl.opengl.GL13.GL_TEXTURE0;
        int envMode = com.rustvulkan.gl.GlState.texEnvMode(lmUnit);
        int envCombine = com.rustvulkan.gl.GlState.texEnvCombineRgb(lmUnit);
        boolean envTint = envMode == 0x8570 && envCombine == 0x8575; // GL_COMBINE, GL_INTERPOLATE
        int probeLen = callProbe(texture, lx, ly, scissor, stencil, envMode, envCombine, envTint, lmUnit);
        // The outline scope changes where the call lands: a record stored in
        // the normal pass must not replay into the outline mask (the silhouette
        // would be missing) and an outline-stamped record must not replay into
        // the scene (a phantom outline draw every frame).
        CALL_PROBE[probeLen++] = outlining ? 1 : 0;
        // The draw-state block (enables, depth, blend, alpha, polygon offset): a part
        // replayed with only a new modelview must have kept all of it, too.
        if (com.rustvulkan.gl.GlStream.live()) {
            System.arraycopy(com.rustvulkan.gl.GlState.state(), 0, CALL_PROBE, probeLen, 16);
            probeLen += 16;
        } else {
            CALL_PROBE[probeLen++] = -1; // never matches a live-mirror probe
        }
        // Last slot: 1 once a full record went out for this handle (a fresh array's
        // zeros must never pass for a previous record).
        // Replays key on (owner, part list): a model part's list is shared by every
        // entity of its type, so a per-list cache would flip between entities.
        if (CALL_SAME.size() > MAX_CALL_SAME) {
            CALL_SAME.clear();
            feed.begin(FeedBuffer.TAG_CALL_OWNER, 8).putInt(-1); // Rust drops its replay bases too
        }
        if (callOwner != sentOwner) {
            feed.begin(FeedBuffer.TAG_CALL_OWNER, 8).putInt(callOwner);
            sentOwner = callOwner;
        }
        long callKey = ((long) callOwner << 32) | (wireHandle & 0xFFFFFFFFL);
        int[] cached = CALL_SAME.computeIfAbsent(callKey, key -> new int[CALL_PROBE.length + 1]);
        int mismatch = java.util.Arrays.mismatch(CALL_PROBE, 0, probeLen, cached, 0, probeLen);
        if (mismatch == -1) {
            feed.begin(FeedBuffer.TAG_LIST_CALL_SAME, 8).putInt(wireHandle);
            return;
        }
        // Only the modelview (probe words 0..15) moved — animated or moving entity
        // parts: Rust replays the last full record with the new matrix.
        if (cached[CALL_PROBE.length] == 1 && mismatch < 16
                && java.util.Arrays.mismatch(CALL_PROBE, 16, probeLen, cached, 16, probeLen) == -1) {
            System.arraycopy(CALL_PROBE, 0, cached, 0, 16);
            feed.begin(FeedBuffer.TAG_LIST_CALL_MV, 72).putInt(wireHandle).putInts(CALL_PROBE, 16);
            return;
        }
        System.arraycopy(CALL_PROBE, 0, cached, 0, probeLen);
        cached[CALL_PROBE.length] = 1;
        boolean extended = !identity || scissor || stencil || envTint;
        feed.begin(extended ? FeedBuffer.TAG_LIST_CALL_TEX : FeedBuffer.TAG_LIST_CALL,
                extended ? 332 : 168).putInt(wireHandle).putInt(texture.texture());
        float[] mv = com.rustvulkan.gl.GlState.modelview();
        for (int i = 0; i < 16; i++) {
            feed.putInt(Float.floatToRawIntBits(mv[i]));
        }
        float[] color = GuiCapture.imColorValues();
        for (int i = 0; i < 4; i++) {
            feed.putInt(Float.floatToRawIntBits(color[i]));
        }
        feed.putInt(Float.floatToRawIntBits(lx)).putInt(Float.floatToRawIntBits(ly));
        EntityDrawState.write(feed, texture.sampler());
        if (extended) {
            for (int i = 0; i < 16; i++) {
                feed.putInt(Float.floatToRawIntBits(texMatrix[i]));
            }
            feed.putInt(scissor ? 1 : 0);
            for (int i = 0; i < 4; i++) {
                feed.putInt(scissor ? com.rustvulkan.gl.GlState.scissorBox()[i] : 0);
            }
            feed.putInt(stencil ? 1 : 0);
            for (int i = 0; i < STENCIL_PARAMS.length; i++) {
                feed.putInt(stencil ? com.rustvulkan.gl.GlState.stencil()[i] : 0);
            }
            feed.putInt(envTint ? 1 : 0);
            for (int i = 0; i < 4; i++) {
                feed.putInt(envTint
                        ? Float.floatToRawIntBits(com.rustvulkan.gl.GlState.texEnvColor(lmUnit)[i])
                        : 0);
            }
        }
    }

    /**
     * Marks the start of a frame's entity draws (RenderGlobal.renderEntities head) with the
     * camera the frame's modelviews are relative to, so Rust can re-base them onto its current
     * camera (entity frames arrive once per tick; the camera moves every frame).
     */
    /** The recorded-frame counter (pose dedup keys reset per frame). */
    static int frameIndex() {
        return frames;
    }

    static void frameMarker() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        net.minecraft.entity.Entity view = mc.getRenderViewEntity();
        if (feed == null || view == null) {
            return;
        }
        // Shadow dynamic meshes retire once per recorded frame, before the pose record.
        ShadowCapture.beginFrame();
        // Same resolved camera as WorldFeed sends, including F5 and camera collision.
        writeFrame(feed, frames, CameraCapture.current());
    }

    static void writeFrame(FeedBuffer target, int frame, CameraCapture.Pose pose) {
        sentOwner = 0; // Rust resets the call owner at every frame begin
        target.begin(FeedBuffer.TAG_FRAME, 104).putInt(frame)
                .putInt(Float.floatToRawIntBits(pose.transform().yaw())).putInt(Float.floatToRawIntBits(pose.transform().pitch()))
                .putLongs(new long[] {Double.doubleToRawLongBits(pose.x()), Double.doubleToRawLongBits(pose.y()), Double.doubleToRawLongBits(pose.z())});
        for (float value : pose.transform().view()) {
            target.putInt(Float.floatToRawIntBits(value));
        }
    }

    // --- Vanilla post-effect shaders (nausea, mob vision): the active
    // shaders/post/*.json name maps to a native effect id, emitted per frame.

    private static volatile int postEffect;

    /** {@code EntityRenderer.loadShader}/{@code stopUseShader} hooks land here —
     * {@code null} location clears the effect. */
    public static void postEffect(net.minecraft.util.ResourceLocation loc) {
        postEffect = loc == null ? 0 : postEffectId(loc.getPath());
    }

    /** The active vanilla post effect's native id (0 = none). */
    public static int postEffectId() {
        return postEffect;
    }

    private static int postEffectId(String path) {
        String name = path;
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.indexOf('.');
        if (dot >= 0) {
            name = name.substring(0, dot);
        }
        return switch (name) {
            case "spider" -> 1;
            case "invert", "enderman" -> 2;
            case "creeper", "green" -> 3;
            case "post" -> 4;
            case "desaturate" -> 5;
            case "sobel" -> 6;
            case "flip" -> 7;
            case "wobble" -> 8;
            case "bumpy" -> 9;
            case "bits" -> 10;
            case "ntsc" -> 11;
            case "scan_pincushion" -> 12;
            case "deconverge" -> 13;
            case "blur" -> 14;
            case "phosphor" -> 15;
            case "notch" -> 16;
            case "outline" -> 17;
            case "blobs", "blobs2" -> 18;
            case "art" -> 19;
            case "antialias", "fxaa" -> 20;
            case "color_convolve" -> 21;
            default -> 0;
        };
    }

    /** Whether a {@code rustvulkan-vanilla-off.txt} token is live (mixins live in another package). */
    public static boolean vanillaOff(String token) {
        return VanillaOff.enabled(token);
    }

    /** Called once per rendered frame (RenderTickEvent END). */
    private static int rvEndCalls, rvEndEmitted, rvBegins, rvArms;
    private static long rvCycleLogAt;

    public static void endFrame() {
        rvEndCalls++;
        if (System.nanoTime() >= rvCycleLogAt) {
            rvCycleLogAt = System.nanoTime() + 5_000_000_000L;
            RustVulkanMod.LOGGER.info(
                    "frame cycle: arms={} begins={} endCalls={} ends={} skipped={} recording={}",
                    rvArms, rvBegins, rvEndCalls, rvEndEmitted, skippedFrames, recording);
            rvArms = rvBegins = rvEndCalls = rvEndEmitted = 0;
        }
        CaptureTimer.frame();
        GuiCapture.endFrame();
        // Verify after the frame's suppression scopes close: inside a scope the
        // real masks are off while the mirror holds the logical state, which is
        // the intended divergence — the verify must see the restored state.
        if (com.rustvulkan.gl.GlStream.live() && !com.rustvulkan.GlStub.on) {
            com.rustvulkan.gl.GlMirror.verify();
        }
        if (recording) {
            rvEndEmitted++;
            ShadowCapture.finishFrame();
            EntityTextures.finishFrame();
            for (int i = passDraws; i < PASS_MESHES.size(); i++) {
                PASS_MESHES.get(i).retire(feed);
            }
            feed.begin(FeedBuffer.TAG_POST_EFFECT, 8).putInt(postEffect);
            feed.begin(FeedBuffer.TAG_FRAME_END, 4);
            feed.flush();
        }
        ShadowCapture.clearScope();
        JavaModelCapture.resetFrame();
        inEntityPass = false;
        recording = false;
        frames++;
        if (skippedFrames != skippedLogged && System.nanoTime() >= nextSkipLog) {
            nextSkipLog = System.nanoTime() + 5_000_000_000L;
            RustVulkanMod.LOGGER.warn(
                    "entity capture: {} frame(s) skipped since last report (feed backlog or missing camera)",
                    skippedFrames - skippedLogged);
            skippedLogged = skippedFrames;
        }
        if (DUMP && frames % 100 == 0) {
            RustVulkanMod.LOGGER.info("entity capture: {} immediate draws ({} vertices), {} list calls, {} lists compiled",
                    frameDraws, frameVertices, frameListCalls, compiledLists);
        }
        if (drawProbeOn() && (frames % 15 == 0 || probeVbo > 0 || probeDrops[0] > 0
                || probeDrops[1] > 0 || probeDrops[2] > 0 || probeDrops[3] > 0
                || probeDrops[4] > 0 || probeDrops[5] > 0)) {
            RustVulkanMod.LOGGER.info(
                    "drawprobe f={} passDraws={} outOfPass={} vboSeen={} drops[rec,native,shadow,fboNoMesh,off/outside,fail]={} failWhy[guard,program,snapshot,update]={}",
                    frames, passDraws, probeOutOfPass, probeVbo,
                    java.util.Arrays.toString(probeDrops), java.util.Arrays.toString(probeFailWhy));
        }
        java.util.Arrays.fill(probeDrops, 0);
        java.util.Arrays.fill(probeFailWhy, 0);
        probeVbo = 0;
        probeOutOfPass = 0;
        frameDraws = 0;
        frameVertices = 0;
        frameListCalls = 0;
        passDraws = 0;
    }

}
