/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.gl.GlState;
import com.rustvulkan.javagpu.JavaTextures;
import com.rustvulkan.javagpu.MeshPipeline;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;

import java.lang.foreign.MemorySegment;

/**
 * The world half of the tessellator implementation: every
 * {@code Tessellator.draw} inside the entity and tile-entity pass that no
 * semantic path owns is drawn here, from the vertices the caller built and the
 * fixed-function state it left (matrices, textures on units 0 and 1, colour,
 * depth, blend, alpha test). Arrows, experience orbs, falling blocks and TNT,
 * beacon beams, item frames' maps, FastTESR batches, and whatever a mod's
 * renderer tessellates all arrive this way, with no knowledge of what they are.
 *
 * <p>This is not a fallback to vanilla GL (nothing of that is ever shown): it
 * is our implementation of the API, the layer under the semantic funnels. Model
 * parts ({@code ModelRenderer}) never reach it, they go through poses.
 *
 * <p>The frame's meshes are recorded after the opaque terrain layers and
 * before the translucent one, where vanilla draws entities, so they show
 * through water and stained glass.
 *
 * <p>Fixed-function lighting is computed per vertex from the normals and the
 * GL light state, and line modes are widened into screen-space quads.
 * Immediate-mode ({@code glBegin}) draws in the pass arrive the same way.
 * Fog follows the draw's GL_FOG enable, per vertex and by eye depth (planar
 * even when the game asked for radial fog).
 */
public final class JavaWorldMesh {
    private static MeshPipeline pipeline;
    private static boolean frameOpen;
    private static int runs;
    private static int[] runTexture = new int[64];
    private static int[] runTexture1 = new int[64];
    private static int[] runStart = new int[64];
    private static int[] runCount = new int[64];
    // Health counters for the probe summary.
    private static int draws;
    private static int rejected;
    private static int missingTextures;
    private static final float[] FOG = new float[8];
    private static int[] runKind = new int[64];
    /** This frame's uploaded batch offsets (one upload serves both draws). */
    private static long[] offsets;

    private JavaWorldMesh() {
    }

    public static void attach(MeshPipeline target) {
        pipeline = target;
    }

    public static void detach() {
        pipeline = null;
        frameOpen = false;
    }

    public static String digest() {
        return "wmesh=" + draws + (rejected > 0 ? " rej" + rejected : "")
                + (missingTextures > 0 ? " miss" + missingTextures : "");
    }

    /** {@code JavaTerrain.beginLayer}: a world frame starts. */
    public static void beginFrame() {
        MeshPipeline target = pipeline;
        if (target == null) {
            return;
        }
        target.beginFrame();
        offsets = null;
        runs = 0;
        frameOpen = true;
        worldFog();
    }

    /** Opens the frame unless something earlier in it (the sky scope, which
     * runs before the terrain) already did. */
    public static void ensureFrame() {
        if (!frameOpen) {
            beginFrame();
        }
    }

    /** The fog state now is the world's: fogged meshes use it. */
    public static void worldFog() {
        MeshPipeline target = pipeline;
        if (target != null) {
            FogCapture.snapshot(FOG);
            target.setFog(FOG);
        }
    }

    /** A draw in the sky or cloud scope that is not vanilla's surface sky:
     * the End sky, a dimension's own sky or cloud renderer. */
    static boolean skyScope(java.nio.ByteBuffer data, int vertices, int stride, int[] elements,
            int elementEntries, int mode, boolean clouds) {
        if (pipeline == null || GlState.program() != 0 || GuiCapture.fboBlit() || GuiCapture.offscreen()) {
            return false;
        }
        ensureFrame();
        emit(data, vertices, stride, elements, elementEntries, mode, clouds ? LATE : SKY);
        return true;
    }

    /** The probe consumed the frame (presented or skipped). */
    public static void endFrame() {
        frameOpen = false;
        runs = 0;
        offsets = null;
        MeshPipeline target = pipeline;
        if (target != null) {
            target.beginFrame();
        }
    }

    /** {@code Tessellator.draw} HEAD inside the entity pass (client thread). */
    static void tessellator(BufferBuilder buffer) {
        if (wanted() && EntityCapture.snapshotHead(buffer)) {
            emit(buffer.getByteBuffer().duplicate(), EntityCapture.snapVertices, EntityCapture.snapStride,
                    EntityCapture.SNAP_ELEMENTS, EntityCapture.snapElementCount, EntityCapture.snapMode, ENTITY);
        }
    }

    /** Whether text drawn now belongs to the world frame (the GUI overlay
     * scope is the caller's check). */
    static boolean textWanted() {
        return pipeline != null && frameOpen && GlState.program() == 0 && !EntityCapture.outlining()
                && !GuiCapture.fboBlit() && !GuiCapture.offscreen();
    }

    private static final java.nio.ByteBuffer GLYPH = java.nio.ByteBuffer.allocate(80)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN);
    /** position float3 at 0, texture coordinate float2 at 12. */
    private static final int[] GLYPH_ELEMENTS = {0, 0, 3, 0, 3, 0, 2, 12};

    /** One glyph of world text as vanilla's triangle strip: top-left,
     * bottom-left, top-right, bottom-right, 7.99 tall, sheared by
     * {@code shear} for italics. Drawn under the current GL state, with the
     * font page bound on unit 0 and the text colour as the GL colour. */
    static void glyph(float x, float y, float wide, float shear, float u0, float v0, float u1, float v1) {
        java.nio.ByteBuffer b = GLYPH;
        b.putFloat(0, x + shear).putFloat(4, y).putFloat(8, 0.0F).putFloat(12, u0).putFloat(16, v0);
        b.putFloat(20, x - shear).putFloat(24, y + 7.99F).putFloat(28, 0.0F).putFloat(32, u0).putFloat(36, v1);
        b.putFloat(40, x + wide + shear).putFloat(44, y).putFloat(48, 0.0F).putFloat(52, u1).putFloat(56, v0);
        b.putFloat(60, x + wide - shear).putFloat(64, y + 7.99F).putFloat(68, 0.0F).putFloat(72, u1).putFloat(76, v1);
        int kind = "hand".equals(GuiCapture.scopeName()) ? HAND : EntityCapture.inEntityPass() ? ENTITY : LATE;
        emit(b, 4, 20, GLYPH_ELEMENTS, 8, 5, kind);
    }

    /** Run kinds: where in the frame a run is drawn. */
    public static final int ENTITY = 0;
    public static final int LATE = 1;
    public static final int HAND = 2;
    public static final int SKY = 3;

    /** A draw inside the first-person hand scope that no pose path took (the
     * held map's paper and picture, a mod's hand overlay): drawn with the
     * hand, after the depth clear, under the hand projection GL had set. */
    static boolean handScope(java.nio.ByteBuffer data, int vertices, int stride, int[] elements,
            int elementEntries, int mode) {
        if (pipeline == null || !frameOpen || GlState.program() != 0 || GuiCapture.fboBlit()
                || GuiCapture.offscreen()) {
            return false;
        }
        emit(data, vertices, stride, elements, elementEntries, mode, HAND);
        return true;
    }

    /** Whether the frame recorded any run of {@code kind}. */
    public static boolean has(int kind) {
        for (int i = 0; i < runs; i++) {
            if (runKind[i] == kind) {
                return true;
            }
        }
        return false;
    }

    /** A draw in a world scope after the entity pass ({@code RenderWorldLastEvent}
     * handlers, the world border): world geometry that must be depth-tested
     * against the world, so it is recorded here and drawn at the end of the
     * world pass, not in the GUI stream after the hand cleared the depth
     * buffer (where it showed through walls). True when taken. */
    static boolean worldScope(java.nio.ByteBuffer data, int vertices, int stride, int[] elements,
            int elementEntries, int mode) {
        if (pipeline == null || !frameOpen || GlState.program() != 0 || GuiCapture.fboBlit()
                || GuiCapture.offscreen()) {
            return false;
        }
        emit(data, vertices, stride, elements, elementEntries, mode, LATE);
        return true;
    }

    /** {@code glEnd} inside the entity pass: the immediate-mode vertices are
     * in {@code EntityCapture.SNAP} with the snap header fields set. */
    static void immediate() {
        if (wanted() && EntityCapture.snapVertices > 0) {
            emit(java.nio.ByteBuffer.wrap(EntityCapture.SNAP), EntityCapture.snapVertices,
                    EntityCapture.snapStride, EntityCapture.SNAP_ELEMENTS, EntityCapture.snapElementCount,
                    EntityCapture.snapMode, ENTITY);
        }
    }

    private static boolean wanted() {
        return pipeline != null && frameOpen
                // A semantic path owns this scope's draws (nameplates, compare mode).
                && !EntityCapture.nativeEntitySuppressed()
                // The glow replay redraws glowing entities for the outline
                // mask, in outline-mode GL state with depth always passing:
                // in the scene that is a black copy of the entity over
                // everything (its display lists replay as immediate mode).
                && !EntityCapture.outlining()
                // A GLSL program is bound (vanilla's post chains, a mod's shader):
                // the vertices mean whatever that program makes of them, not
                // fixed-function geometry. The entity-outline blur draws
                // screen-sized quads this way, in the middle of the entity pass.
                && GlState.program() == 0
                // Ground shadows are drawn by JavaShadows.
                && !ShadowCapture.scoped()
                // Draws into an offscreen framebuffer (the glow outline mask)
                // never reach the scene.
                && !GuiCapture.fboBlit() && !GuiCapture.offscreen();
    }

    private static void emit(java.nio.ByteBuffer data, int vertices, int stride, int[] elements,
            int elementEntries, int mode, int kind) {
        MeshPipeline target = pipeline;
        // Fixed-function texturing reads a unit's binding only while its
        // GL_TEXTURE_2D target is enabled.
        int texture = GlState.texture2d(0) ? GlState.boundTexture(0) : 0;
        if (texture != 0) {
            JavaTextures.captureAtEmission(texture, 0);
        }
        int texture1 = GlState.texture2d(1) ? GlState.boundTexture(1) : 0;
        if (texture1 != 0 && texture1 != JavaTerrain.lightmapGlId()) {
            JavaTextures.captureAtEmission(texture1, 1);
        }
        float[] c = GuiCapture.imColorValues();
        int color = ((int) (c[0] * 255) & 0xff) | (((int) (c[1] * 255) & 0xff) << 8)
                | (((int) (c[2] * 255) & 0xff) << 16) | (((int) (c[3] * 255) & 0xff) << 24);
        int framebufferHeight = Minecraft.getMinecraft().displayHeight;
        boolean scissored = GlState.scissorTest();
        int sx = 0;
        int sy = 0;
        int sw = 0;
        int sh = 0;
        if (scissored) {
            int[] box = GlState.scissorBox();
            sx = box[0];
            sy = Math.max(0, framebufferHeight - (box[1] + box[3]));
            sw = box[2];
            sh = box[3];
        }
        int[] viewport = GlState.viewport();
        int[] state = GlState.state();
        int start = JavaText.meshInto(target, texture, data,
                vertices, stride, elements, elementEntries, mode, color,
                GlState.modelview(), GlState.projection(), scissored, sx, sy, sw, sh,
                viewport[0], Math.max(0, framebufferHeight - (viewport[1] + viewport[3])), viewport[2], viewport[3],
                state[0], state[1], state[8], Float.intBitsToFloat(state[9]),
                state[2], state[3], state[4], state[5], texture1, true);
        if (start < 0) {
            rejected++;
            return;
        }
        draws++;
        if (runs > 0 && runKind[runs - 1] == kind && runTexture[runs - 1] == texture && runTexture1[runs - 1] == texture1
                && runStart[runs - 1] + runCount[runs - 1] == start) {
            runCount[runs - 1]++;
            return;
        }
        if (runs == runTexture.length) {
            int grown = runs * 2;
            runTexture = java.util.Arrays.copyOf(runTexture, grown);
            runTexture1 = java.util.Arrays.copyOf(runTexture1, grown);
            runStart = java.util.Arrays.copyOf(runStart, grown);
            runCount = java.util.Arrays.copyOf(runCount, grown);
            runKind = java.util.Arrays.copyOf(runKind, grown);
        }
        runKind[runs] = kind;
        runTexture[runs] = texture;
        runTexture1[runs] = texture1;
        runStart[runs] = start;
        runCount[runs] = 1;
        runs++;
    }

    /** {@code JavaTerrain.draw}: the frame's meshes, in emission order. The
     * entity-pass meshes go between the opaque and translucent terrain layers;
     * the {@link #LATE} ones (world scopes after the entity pass) at the end of
     * the world pass, the {@link #HAND} ones with the first-person hand. */
    public static void draw(MemorySegment pass, int surfaceWidth, int surfaceHeight, int kind) {
        MeshPipeline target = pipeline;
        if (target == null || !frameOpen || runs == 0) {
            return;
        }
        if (offsets == null) {
            offsets = target.upload(surfaceWidth, surfaceHeight);
        }
        for (int i = 0; i < runs; i++) {
            if (runKind[i] != kind) {
                continue;
            }
            // The lightmap is the Java-uploaded texture, not a GL capture.
            int texture1 = runTexture1[i];
            MemorySegment view = JavaTextures.viewFor(runTexture[i]);
            MemorySegment view1 = texture1 == 0 ? JavaTextures.viewFor(0)
                    : texture1 == JavaTerrain.lightmapGlId() ? JavaTextures.viewFor(JavaTerrain.lightKey())
                            : JavaTextures.viewFor(texture1);
            if (view.equals(MemorySegment.NULL) || view1.equals(MemorySegment.NULL)) {
                missingTextures++;
                continue;
            }
            target.draw(pass, offsets,
                    target.bindGroupFor(runTexture[i], texture1, view, view1, JavaTextures.samplerFlags(runTexture[i])),
                    runStart[i], runCount[i]);
        }
    }
}
