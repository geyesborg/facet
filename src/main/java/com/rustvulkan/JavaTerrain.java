/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;

import com.rustvulkan.javagpu.JavaTextures;
import com.rustvulkan.javagpu.TerrainPipeline;
import com.rustvulkan.mixin.VertexBufferAccessor;

import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;

/** Java-owned terrain (experimental, behind the {@code javaterrain} vanilla-off token).
 *
 * <p>Vanilla compiles chunks itself (Java, on its worker threads) and uploads each layer
 * into a {@link VertexBuffer}; those bytes go straight into {@link TerrainPipeline}'s
 * persistent arena. Each frame vanilla's own visibility walk feeds
 * {@code ChunkRenderContainer.addRenderChunk}, which becomes one terrain draw. No Rust
 * meshing, no feed records, no per-frame vertex traffic. */
public final class JavaTerrain {
    private static TerrainPipeline pipeline;
    private static com.rustvulkan.javagpu.SkyPipeline sky;

    private static com.rustvulkan.javagpu.CloudPipeline clouds;
    /** The solid layer started this frame: clouds recorded later draw after the
     * terrain (camera above the clouds), earlier ones before it, as in vanilla. */
    private static boolean terrainBegun;

    public static void attachClouds(com.rustvulkan.javagpu.CloudPipeline target) {
        clouds = target;
    }

    /** RenderGlobal.renderClouds HEAD: true when the Java clouds replace vanilla's. */
    public static boolean replaceClouds(float partialTicks, int pass, double x, double y, double z, int ticks) {
        return clouds != null && pipeline != null && enabled()
                && net.minecraft.client.Minecraft.getMinecraft().gameSettings.shouldRenderClouds() != 0
                && JavaClouds.replace(partialTicks, pass, x, y, z, ticks, !terrainBegun);
    }

    public static void attachSky(com.rustvulkan.javagpu.SkyPipeline target) {
        sky = target;
    }

    /** RenderGlobal.renderSky HEAD: true when the Java sky replaces vanilla's. */
    public static boolean replaceSky(float partialTicks, int pass) {
        return sky != null && pipeline != null && enabled() && JavaSky.replace(partialTicks, pass);
    }
    private static double viewX;
    private static double viewY;
    private static double viewZ;
    private static boolean frameOpen;
    private static int atlasId;
    /** Synthetic texture key for the Java-uploaded lightmap (never a GL name). */
    private static final int LIGHT_KEY = Integer.MIN_VALUE + 1;
    private static final ByteBuffer LIGHT_RGBA = ByteBuffer.allocateDirect(256 * 4)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN);
    private static long nextLog;
    private static final float[] MVP = new float[16];
    private static final float[] FOG = new float[8];

    private JavaTerrain() {
    }

    public static boolean enabled() {
        return EntityCapture.vanillaOff("javaterrain");
    }

    /** The Java renderer draws this frame's terrain itself: vanilla's own
     * chunk draw calls have no visible effect. */
    public static boolean drawsTerrain() {
        return pipeline != null && frameOpen && enabled();
    }

    public static void attach(TerrainPipeline target) {
        pipeline = target;
    }

    public static void detach() {
        pipeline = null;
    }

    /** A world frame was recorded since the probe last consumed one. */
    public static boolean frameOpen() {
        return frameOpen;
    }

    /** The probe consumed this game frame, presented or skipped. The world
     * state recorded for it must not reach the next one: without this the
     * last world frame kept drawing behind every menu after leaving a world,
     * clouds recorded after a skipped frame were always classified as "after
     * terrain", and first-person hand draws piled up across skipped frames. */
    public static void endFrame() {
        frameOpen = false;
        terrainBegun = false;
        JavaClouds.beginFrame();
        JavaSky.endFrame();
        JavaEntities.endFrame();
        JavaWorldMesh.endFrame();
    }

    private static int lightmapGlId;
    private static int surfaceWidth = 1;
    private static int surfaceHeight = 1;
    private static MemorySegment drawPass = MemorySegment.NULL;
    /** Recorded between the opaque and translucent terrain layers. */
    private static final Runnable BETWEEN_LAYERS =
            () -> JavaWorldMesh.draw(drawPass, surfaceWidth, surfaceHeight, JavaWorldMesh.ENTITY);

    /** The GL name of vanilla's lightmap texture this frame: draws that bind
     * it sample the Java-uploaded copy ({@link #lightKey}) instead. */
    public static int lightmapGlId() {
        return lightmapGlId;
    }

    /** The probe's surface size in pixels. */
    public static void surface(int width, int height) {
        surfaceWidth = Math.max(width, 1);
        surfaceHeight = Math.max(height, 1);
    }

    /** The synthetic key of the per-frame lightmap texture (entities sample it too). */
    public static int lightKey() {
        return LIGHT_KEY;
    }

    /** {@code VertexBuffer.bufferData} TAIL (client thread). */
    public static void uploaded(int glBuffer, net.minecraft.client.renderer.vertex.VertexFormat format, int vertexCount,
            ByteBuffer data) {
        // GPU-mesher direct output consumes its registration here whether or
        // not the pipeline can take it: the staging reference must be released
        // exactly once. Vanilla always calls bufferData, even for the empty
        // builders of GPU-direct layers.
        com.rustvulkan.javagpu.GpuMeshAsync.DirectCopy direct = com.rustvulkan.javagpu.GpuMeshAsync.takeDirect(glBuffer);
        invalidateOwner(glBuffer, false);
        TerrainPipeline target = pipeline;
        if (target == null || !enabled() || !data.isDirect()
                || format != net.minecraft.client.renderer.vertex.DefaultVertexFormats.BLOCK) {
            if (direct != null) {
                com.rustvulkan.wgpu.WebGPU.wgpuBufferRelease(direct.staging);
            }
            return;
        }
        if (direct != null) {
            target.uploadGpu(glBuffer, direct.staging, direct.srcOffset, direct.vertices);
            com.rustvulkan.wgpu.WebGPU.wgpuBufferRelease(direct.staging);
            return;
        }
        // Opaque chunk layers are stored sorted by facing; the translucent
        // layer keeps vanilla's distance order, and a BLOCK-format buffer that
        // is not a chunk layer upload (a mod's own) is left as it is.
        target.upload(glBuffer, MemorySegment.ofBuffer(data), vertexCount, uploadLayer >= 0 && uploadLayer < 3);
    }

    private static int uploadLayer = -1;

    /** {@code ChunkRenderDispatcher.uploadChunk} on the client thread: the
     * layer being uploaded, -1 outside it. */
    public static void uploadLayer(int layer) {
        uploadLayer = layer;
    }

    public static void deleted(int glBuffer) {
        invalidateOwner(glBuffer, true);
        TerrainPipeline target = pipeline;
        if (target != null) {
            target.release(glBuffer);
        }
    }

    /** {@code RenderGlobal.renderBlockLayer} HEAD: the camera matrices are live. */
    public static void beginLayer(BlockRenderLayer layer) {
        TerrainPipeline target = pipeline;
        if (target == null || layer != BlockRenderLayer.SOLID || !enabled()) {
            return;
        }
        float[] pj = com.rustvulkan.gl.GlState.projection();
        float[] mv = com.rustvulkan.gl.GlState.modelview();
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                MVP[c * 4 + r] = pj[r] * mv[c * 4] + pj[4 + r] * mv[c * 4 + 1]
                        + pj[8 + r] * mv[c * 4 + 2] + pj[12 + r] * mv[c * 4 + 3];
            }
        }
        FogCapture.snapshot(FOG);
        target.beginFrame(MVP, mv, FOG);
        // "facing" in the skip file (measurement aid): draw every quad.
        if (!GpuSkip.is("facing")) {
            target.camera(pj, mv);
        }
        JavaEntities.beginFrame(pj, mv, viewX, viewY, viewZ);
        JavaParticles.beginFrame(pj, mv, FOG, viewX, viewY, viewZ);
        JavaSelection.beginFrame(pj, mv, viewX, viewY, viewZ);
        JavaDamage.beginFrame(pj, mv, FOG);
        JavaWeather.beginFrame(pj, mv, FOG, viewX, viewY, viewZ);
        JavaLeashes.beginFrame(viewX, viewY, viewZ);
        JavaNameplates.beginFrame(viewX, viewY, viewZ);
        // Not a reset: the sky scope may already have recorded meshes.
        JavaWorldMesh.ensureFrame();
        JavaWorldMesh.worldFog();
        lightmapGlId = ((com.rustvulkan.mixin.EntityRendererAccessor) net.minecraft.client.Minecraft.getMinecraft()
                .entityRenderer).rvLightmapTexture().getGlTextureId();
        frameOpen = true;
        terrainBegun = true;
        atlasId = 0;
        // Vanilla keeps the lightmap's CPU copy (updateLightmap writes it every
        // frame): upload it straight, no GL readback.
        int[] argb = ((com.rustvulkan.mixin.EntityRendererAccessor) net.minecraft.client.Minecraft.getMinecraft()
                .entityRenderer).rvLightmapColors();
        for (int i = 0; i < 256; i++) {
            int c = argb[i];
            LIGHT_RGBA.putInt(i * 4, (c >>> 16 & 0xff) | (c & 0xff00) | (c & 0xff) << 16 | 0xff000000);
        }
        JavaTextures.putPixels(LIGHT_KEY, 16, 16, LIGHT_RGBA);
    }

    /** {@code ChunkRenderContainer.initialize}: the interpolated view position. */
    public static void view(double x, double y, double z) {
        viewX = x;
        viewY = y;
        viewZ = z;
    }

    /** {@code ChunkRenderContainer.addRenderChunk}: one visible, non-empty chunk layer. */
    public static void add(RenderChunk chunk, BlockRenderLayer layer) {
        TerrainPipeline target = pipeline;
        if (target == null || !frameOpen) {
            return;
        }
        if (atlasId == 0) {
            // Inside renderBlockLayer: atlas on unit 0, lightmap on unit 1.
            atlasId = com.rustvulkan.gl.GlState.boundTexture(0);
            // Vanilla's atlas has gameSettings.mipmapLevels levels above the base.
            JavaTextures.captureMipmapped(atlasId, 0,
                    net.minecraft.client.Minecraft.getMinecraft().gameSettings.mipmapLevels + 1);
        }
        TerrainChunk cached = (TerrainChunk) chunk;
        if (cached.rvStamp() != TerrainPipeline.stamp()) {
            refresh(target, cached, chunk);
        }
        int ordinal = layer.ordinal();
        long entry = cached.rvEntry(ordinal);
        if (entry < 0) {
            return;
        }
        target.add(entry, cached.rvGroups(ordinal), (float) (cached.rvX() - viewX),
                (float) (cached.rvY() - viewY), (float) (cached.rvZ() - viewZ), ordinal);
    }

    /** Re-reads a render chunk's position and its layers' arena entries. */
    private static void refresh(TerrainPipeline target, TerrainChunk cached, RenderChunk chunk) {
        long[] entries = REFRESH;
        int[][] groups = REFRESH_GROUPS;
        for (int i = 0; i < 4; i++) {
            VertexBuffer buffer = chunk.getVertexBufferByLayer(i);
            int id = buffer == null ? 0 : ((VertexBufferAccessor) buffer).rvGlBufferId();
            entries[i] = buffer == null ? -1L : target.entry(id);
            if (buffer != null) {
                OWNERS.put(id, cached);
            }
            groups[i] = buffer == null || i == 3 ? null : target.groups(id);
        }
        BlockPos pos = chunk.getPosition();
        cached.rvSet(TerrainPipeline.stamp(), pos.getX(), pos.getY(), pos.getZ(), entries[0], entries[1],
                entries[2], entries[3], groups[0], groups[1], groups[2]);
    }

    private static final long[] REFRESH = new long[4];
    /** GL buffer name -> the render chunk caching its arena entry. */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<TerrainChunk> OWNERS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    private static void invalidateOwner(int glBuffer, boolean forget) {
        TerrainChunk owner = forget ? OWNERS.remove(glBuffer) : OWNERS.get(glBuffer);
        if (owner != null) {
            owner.rvInvalidate();
        }
    }
    private static final int[][] REFRESH_GROUPS = new int[4][];

    private static final float[] CLEAR = new float[3];

    // Chunk-compile timing (vanilla worker threads): count, summed nanos, max nanos.
    private static final ThreadLocal<long[]> COMPILE_START = ThreadLocal.withInitial(() -> new long[1]);
    private static final java.util.concurrent.atomic.LongAdder COMPILES = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder COMPILE_NANOS = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAccumulator COMPILE_MAX =
            new java.util.concurrent.atomic.LongAccumulator(Math::max, 0);
    // Sliding window over the last 512 compiles so steady-state cost is visible
    // even while the cumulative average is still dominated by world-load JIT.
    private static final int COMPILE_WINDOW = 512;
    private static final long[] WINDOW_NANOS = new long[COMPILE_WINDOW];
    private static final java.util.concurrent.atomic.AtomicLong WINDOW_SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    public static void compileStart() {
        COMPILE_START.get()[0] = System.nanoTime();
    }

    public static void compileEnd() {
        long took = System.nanoTime() - COMPILE_START.get()[0];
        COMPILES.increment();
        COMPILE_NANOS.add(took);
        COMPILE_MAX.accumulate(took);
        WINDOW_NANOS[(int) (WINDOW_SEQ.getAndIncrement() & (COMPILE_WINDOW - 1))] = took;
    }

    private static double compileWindowMs() {
        long count = Math.min(COMPILES.sum(), COMPILE_WINDOW);
        if (count == 0) {
            return 0.0;
        }
        long sum = 0;
        for (long v : WINDOW_NANOS) {
            sum += v;
        }
        return sum / 1e6 / count;
    }

    /** Vanilla's frame clear colour (EntityRenderer.updateFogColor feeds glClearColor
     * with the fog colour) while a world is rendering; null otherwise. */
    public static float[] clearColor() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (pipeline == null || !frameOpen || mc.world == null || !enabled()) {
            return null;
        }
        com.rustvulkan.mixin.EntityRendererAccessor renderer = (com.rustvulkan.mixin.EntityRendererAccessor) mc.entityRenderer;
        CLEAR[0] = renderer.getRvFogRed();
        CLEAR[1] = renderer.getRvFogGreen();
        CLEAR[2] = renderer.getRvFogBlue();
        return CLEAR;
    }

    /** Probe pass: draws the latest world frame's terrain. */
    public static void draw(MemorySegment pass) {
        TerrainPipeline target = pipeline;
        if (target == null || !frameOpen) {
            return;
        }
        if (GpuSkip.is("world")) {
            terrainBegun = false;
            JavaClouds.beginFrame();
            return;
        }
        com.rustvulkan.javagpu.SkyPipeline skyTarget = sky;
        if (skyTarget != null && !GpuSkip.is("sky")) {
            skyTarget.draw(pass, JavaSky.frame(), JavaSky.MVP, JavaSky.MV, JavaSky.FOG,
                    JavaTextures.viewFor(JavaSky.sunTexture), JavaTextures.viewFor(JavaSky.moonTexture));
        }
        // A sky drawn by the game itself (the End's, a mod dimension's sky
        // renderer): its meshes, behind everything.
        JavaWorldMesh.draw(pass, surfaceWidth, surfaceHeight, JavaWorldMesh.SKY);
        if (clouds != null && JavaClouds.beforeTerrain && !GpuSkip.is("clouds")) {
            clouds.draw(pass, JavaTextures.viewFor(JavaClouds.texture));
        }
        if (!GpuSkip.is("entities")) {
            JavaEntities.draw(pass);
        }
        drawPass = pass;
        // "scissor" in the skip file (measurement aid): terrain runs its
        // vertex work but shades one pixel, which separates the two costs.
        TerrainPipeline.solidShader = !GpuSkip.is("solidfs");
        boolean pinhole = GpuSkip.is("scissor");
        if (pinhole) {
            com.rustvulkan.wgpu.WebGPU.wgpuRenderPassEncoderSetScissorRect(pass, 0, 0, 1, 1);
        }
        if (GpuSkip.is("terrain")
                || !target.draw(pass, JavaTextures.viewFor(atlasId), JavaTextures.viewFor(LIGHT_KEY), BETWEEN_LAYERS)) {
            if (!GpuSkip.is("wmesh")) {
                BETWEEN_LAYERS.run();
            }
        }
        drawPass = MemorySegment.NULL;
        if (pinhole) {
            com.rustvulkan.wgpu.WebGPU.wgpuRenderPassEncoderSetScissorRect(pass, 0, 0, surfaceWidth, surfaceHeight);
        }
        JavaSelection.draw(pass);
        JavaDamage.draw(pass, JavaTextures.viewFor(LIGHT_KEY));
        if (!GpuSkip.is("particles")) {
            JavaParticles.draw(pass, JavaTextures.viewFor(LIGHT_KEY));
        }
        if (!GpuSkip.is("weather")) {
            JavaWeather.draw(pass, JavaTextures.viewFor(LIGHT_KEY));
        }
        com.rustvulkan.javagpu.CloudPipeline cloudTarget = clouds;
        if (cloudTarget != null && !JavaClouds.beforeTerrain && !GpuSkip.is("clouds")) {
            cloudTarget.draw(pass, JavaTextures.viewFor(JavaClouds.texture));
        }
        // World-scope draws after the entity pass (RenderWorldLast handlers).
        JavaWorldMesh.draw(pass, surfaceWidth, surfaceHeight, JavaWorldMesh.LATE);
        terrainBegun = false;
        JavaClouds.beginFrame();
        long now = System.nanoTime();
        if (now >= nextLog) {
            nextLog = now + 10_000_000_000L;
            System.err.println("[javaterrain] draws=" + target.drawCount() + " sections=" + target.lastSections()
                    + " quads=" + target.lastQuads() + "/" + target.lastTotalQuads() + " lookups=" + target.takeLookups() + " stamp="
                    + TerrainPipeline.stamp() + " resident=" + target.residentChunks()
                    + " pages=" + target.pages() + " arenaMiB=" + (target.arenaBytes() >> 20) + " freeMiB=" + (target.freeBytes() >> 20)
                    + " grows=" + target.grows() + " indirect=" + target.indirect()
                    + " compiles=" + COMPILES.sum() + " compileAvgMs="
                    + String.format(java.util.Locale.ROOT, "%.3f", COMPILES.sum() == 0 ? 0.0 : COMPILE_NANOS.sum() / 1e6 / COMPILES.sum())
                    + " compileWinMs=" + String.format(java.util.Locale.ROOT, "%.3f", compileWindowMs())
                    + " compileMaxMs=" + String.format(java.util.Locale.ROOT, "%.2f", COMPILE_MAX.get() / 1e6)
                    + " overflowed=" + target.overflowed() + " atlas=" + atlasId);
        }
    }
}
