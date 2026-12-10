/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.TextPipeline;

/**
 * Java-owned semantic text consumer. Glyphs emitted by {@link TextCapture}
 * land here directly — no wire records, no draw-state capture: the semantic
 * path knows the glyph, its position and its color because it computed them
 * itself.
 *
 * <p>Scope: only GUI-overlay text is taken (the scope opens at
 * {@code setupOverlayRendering}). In-world nameplates and sign text use other
 * transforms and are not covered yet — they must keep falling through.
 *
 * <p>Unicode pages upload lazily on first use, mirroring vanilla's lazy page
 * binding.
 */
public final class JavaText {
    private static TextPipeline pipeline;
    private static com.rustvulkan.javagpu.RectPipeline rects;
    private static com.rustvulkan.javagpu.TexturedRectPipeline texRects;
    private static com.rustvulkan.javagpu.ItemPipeline items;
    private static com.rustvulkan.javagpu.MeshPipeline meshes;
    private static boolean scopeOpen;
    private static boolean fontsReady;
    private static final long[] pagesLoaded = new long[4];
    private static int glyphsThisFrame;

    /** Emission-order op stream: glyphs and rects interleave (a tooltip's
     * background under its text, a strike line over its glyph), so the frame
     * records runs in order and the renderer replays sub-range draws.
     * Type 2 is a textured-rect run; {@code opTex} carries its GL texture id —
     * a texture switch closes the run even though the type doesn't change. */
    // The op stream starts at what vanilla GUIs need and doubles when a frame
    // fills it: a large GUI with HEI emits thousands of runs, and a fixed cap
    // dropped everything after HEI (slot items, the player model).
    private static final int OP_CAP = 1024;
    private static int[] opType = new int[OP_CAP];
    private static int[] opStart = new int[OP_CAP];
    private static int[] opCount = new int[OP_CAP];
    private static int[] opTex = new int[OP_CAP];
    private static int[] opTex1 = new int[OP_CAP];
    private static int ops;
    private static int openType = -1;
    private static int openTex;
    private static int openTex1;

    // -- Retained GUI segments ------------------------------------------------
    // GuiCapture re-records the HUD (segment 1) and the open screen (segment 0)
    // only when something changed and otherwise skips the vanilla code. The
    // emission calls of a recorded segment are logged here (arguments and the
    // GL state they read copied) and replayed on kept frames, so the frame
    // still carries the complete GUI.
    private static java.util.ArrayList<Runnable> recording;
    private static int recordingSegment;
    private static final java.util.Map<Integer, java.util.List<Runnable>> KEPT = new java.util.HashMap<>();
    /** GL texture ids each kept segment draws with; recordingTextures is the open recording's set. */
    private static final java.util.Map<Integer, java.util.Set<Integer>> KEPT_TEXTURES = new java.util.HashMap<>();
    private static java.util.Set<Integer> recordingTextures;
    private static boolean replaying;
    private static float[] replayTexMatrix;

    private JavaText() {
    }

    /** A segment starts re-recording: its emission calls are logged from here. */
    public static void recordBegin(int segment) {
        recording = new java.util.ArrayList<>();
        recordingTextures = new java.util.HashSet<>();
        recordingSegment = segment;
        countOps = new int[8];
    }

    /** The segment finished recording; {@code keep} false discards it (the
     * recording was incomplete, e.g. drawScreen threw). */
    public static void recordEnd(boolean keep) {
        if (recording != null) {
            if (keep) {
                KEPT.put(recordingSegment, recording);
                KEPT_TEXTURES.put(recordingSegment, recordingTextures);
                KEPT_OPS.put(recordingSegment, countOps);
            } else {
                KEPT.remove(recordingSegment);
                KEPT_TEXTURES.remove(recordingSegment);
            }
        }
        recording = null;
        recordingTextures = null;
        countOps = null;
    }

    /** Re-emits a kept segment at the current point of the frame. */
    public static void replay(int segment) {
        java.util.List<Runnable> calls = KEPT.get(segment);
        if (calls == null) {
            return;
        }
        int[] expected = KEPT_OPS.get(segment);
        int[] saved = countOps;
        int[] got = new int[8];
        countOps = got;
        replaying = true;
        try {
            for (Runnable call : calls) {
                call.run();
            }
        } finally {
            replaying = false;
            countOps = saved;
        }
        if (expected != null && !java.util.Arrays.equals(expected, got) && replayMismatches < 8) {
            replayMismatches++;
            System.err.println("[javagui] replay mismatch segment=" + segment + " calls=" + calls.size()
                    + " recordedOps=" + java.util.Arrays.toString(expected)
                    + " replayedOps=" + java.util.Arrays.toString(got));
        }
    }

    /** True when this renderer can replay {@code segment}. GuiCapture must
     * re-record a segment instead of keeping it when the Java renderer is
     * attached but holds no replayable copy (never recorded, or dropped by
     * {@link #textureInvalidated}). Without the Java renderer, retention is
     * the Rust renderer's alone. */
    public static boolean canKeep(int segment) {
        return pipeline == null || (REPLAY_COMPLETE && KEPT.containsKey(segment));
    }

    /** Kept segments replay by default; {@code gui.replay=false} in
     * rustvulkan-dev.properties redraws the GUI every frame instead (A/B aid),
     * and {@link #replayMismatches} reports a replay that emitted different ops. */
    private static final boolean REPLAY_COMPLETE = devFlag("gui.replay", true);

    private static boolean devFlag(String key, boolean fallback) {
        java.util.Properties properties = new java.util.Properties();
        try (java.io.FileInputStream in = new java.io.FileInputStream("rustvulkan-dev.properties")) {
            properties.load(in);
            return Boolean.parseBoolean(properties.getProperty(key, String.valueOf(fallback)));
        } catch (java.io.IOException | IllegalArgumentException ignored) {
            return fallback;
        }
    }

    // Diagnostic: instances per op type produced while recording a segment vs
    // while replaying it. A shortfall names the op type whose emission bypasses
    // the call log. Bounded: the first 8 mismatches are logged.
    private static int[] countOps;
    private static final java.util.Map<Integer, int[]> KEPT_OPS = new java.util.HashMap<>();
    private static int replayMismatches;

    /** JavaTextures dropped {@code glId}: a kept segment drawing with it would
     * replay without its pixels, so it is discarded and re-records next frame. */
    public static void textureInvalidated(int glId) {
        java.util.Iterator<java.util.Map.Entry<Integer, java.util.Set<Integer>>> it = KEPT_TEXTURES.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Integer, java.util.Set<Integer>> entry = it.next();
            if (entry.getValue().contains(glId)) {
                KEPT.remove(entry.getKey());
                it.remove();
            }
        }
    }

    private static void usesTexture(int glId) {
        if (recordingTextures != null && !replaying && glId != 0) {
            recordingTextures.add(glId);
        }
    }

    /** The glyph run at the end of the open recording, if that is what its
     * last entry is. */
    private static GlyphRun glyphRun;

    /** A run of recorded glyphs: packed, x bits, y bits, rgba per glyph. */
    private static final class GlyphRun implements Runnable {
        private int[] data = new int[64];
        private int count;

        void add(int packed, float x, float y, int rgba) {
            if (count == data.length) {
                data = java.util.Arrays.copyOf(data, count * 2);
            }
            data[count] = packed;
            data[count + 1] = Float.floatToRawIntBits(x);
            data[count + 2] = Float.floatToRawIntBits(y);
            data[count + 3] = rgba;
            count += 4;
        }

        @Override
        public void run() {
            for (int i = 0; i < count; i += 4) {
                glyph(data[i], Float.intBitsToFloat(data[i + 1]), Float.intBitsToFloat(data[i + 2]), data[i + 3]);
            }
        }
    }

    private static boolean logging() {
        return recording != null && !replaying;
    }

    public static void attach(TextPipeline target, com.rustvulkan.javagpu.RectPipeline rectTarget,
            com.rustvulkan.javagpu.TexturedRectPipeline texRectTarget,
            com.rustvulkan.javagpu.ItemPipeline itemTarget,
            com.rustvulkan.javagpu.MeshPipeline meshTarget) {
        pipeline = target;
        rects = rectTarget;
        texRects = texRectTarget;
        items = itemTarget;
        meshes = meshTarget;
        fontsReady = false;
    }

    public static void detach() {
        pipeline = null;
        rects = null;
        texRects = null;
        items = null;
        meshes = null;
        fontsReady = false;
        scopeOpen = false;
        java.util.Arrays.fill(pagesLoaded, 0L);
    }

    /** {@code setupOverlayRendering} opened the GUI-overlay scope. */
    public static void begin() {
        scopeOpen = true;
    }

    /** The frame ended (the renderer presented). Closes the overlay scope and
     * resets the op stream; the pipelines' batches reset at the same point. */
    public static void frameRendered() {
        scopeOpen = false;
        glyphsThisFrame = 0;
        ops = 0;
        openType = -1;
    }

    /** Op stream for the frame's ordered replay: type 0 = glyph run,
     * type 1 = rect run; start/len are instance offsets in the type's batch. */
    public static int opCount() {
        return ops;
    }

    public static int opType(int op) {
        return opType[op];
    }

    public static int opStart(int op) {
        return opStart[op];
    }

    public static int opLen(int op) {
        return opCount[op];
    }

    /** The GL texture id of a type-2 run; meaningless for other types. */
    public static int opTex(int op) {
        return opTex[op];
    }

    /** The unit-1 texture id of a type-4 run (0 = multitexturing off). */
    public static int opTex1(int op) {
        return opTex1[op];
    }

    /** Queues a depth clear at this exact emission point — type 5, the clear
     * value's bits in the texture slot. Mods clear the depth buffer mid-frame
     * to layer widget content (the minimap's circular clip is a depth mask
     * over a freshly cleared buffer); without replication the mask writes
     * against stale depth and the clip inverts. */
    public static void depthClear(float depth) {
        if (logging()) {
            recording.add(() -> depthClear(depth));
        }
        op(5, 0, Float.floatToRawIntBits(depth));
    }

    private static void op(int type, int start) {
        op(type, start, 0);
    }

    private static void op(int type, int start, int tex) {
        op(type, start, tex, 0);
    }

    private static void op(int type, int start, int tex, int tex1) {
        if (countOps != null && type < countOps.length) {
            countOps[type]++;
        }
        if (openType == type && openTex == tex && openTex1 == tex1 && ops > 0) {
            opCount[ops - 1]++;
            return;
        }
        if (ops == opType.length) {
            int grown = ops * 2;
            opType = java.util.Arrays.copyOf(opType, grown);
            opStart = java.util.Arrays.copyOf(opStart, grown);
            opCount = java.util.Arrays.copyOf(opCount, grown);
            opTex = java.util.Arrays.copyOf(opTex, grown);
            opTex1 = java.util.Arrays.copyOf(opTex1, grown);
        }
        {
            opType[ops] = type;
            opStart[ops] = start;
            opCount[ops] = 1;
            opTex[ops] = tex;
            opTex1[ops] = tex1;
            ops++;
            openType = type;
            openTex = tex;
            openTex1 = tex1;
        }
    }

    /** Whether a glyph emitted right now lands in the Java batch. Font loading
     * is lazy because the probe initializes before the resource manager. */
    public static boolean active() {
        if (!scopeOpen || pipeline == null) {
            return false;
        }
        if (!fontsReady) {
            fontsReady = JavaFont.uploadBase(pipeline);
        }
        return fontsReady;
    }

    public static int glyphsThisFrame() {
        return glyphsThisFrame;
    }

    /** 2D affine of the modelview the current string is emitted under, as
     * x' = aff0*x + aff2*y + aff4, y' = aff1*x + aff3*y + aff5. */
    private static float aff0 = 1, aff1, aff2, aff3 = 1, aff4, aff5;

    /** Snapshots the current modelview's 2D affine for the glyphs of one
     * string. {@code mv} is GL column-major: x' = m0*x + m4*y + m12 (z=0). */
    public static void setTransform(float[] mv) {
        setTransform(mv, com.rustvulkan.gl.GlState.projection());
    }

    private static void setTransform(float[] mv, float[] pj) {
        if (logging()) {
            float[] mvc = mv.clone();
            float[] pjc = pj.clone();
            recording.add(() -> setTransform(mvc, pjc));
        }
        if (pj[3] != 0f || pj[7] != 0f || pj[11] != 0f || pj[15] != 1f) {
            aff0 = mv[0];
            aff1 = mv[1];
            aff2 = mv[4];
            aff3 = mv[5];
            aff4 = mv[12];
            aff5 = mv[13];
            return;
        }
        // The pipelines apply vanilla's GUI ortho (0..sw, sh..0) themselves, so
        // fold the live projection in relative to it: mods that set their own
        // ortho (minimap widgets drawing in framebuffer pixels) still land
        // where the fixed-function pipeline would put them.
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (scaledRes == null || scaledW != mc.displayWidth || scaledH != mc.displayHeight
                || scaledFactor != mc.gameSettings.guiScale) {
            scaledRes = new net.minecraft.client.gui.ScaledResolution(mc);
            scaledW = mc.displayWidth;
            scaledH = mc.displayHeight;
            scaledFactor = mc.gameSettings.guiScale;
        }
        float sw = scaledRes.getScaledWidth();
        float sh = scaledRes.getScaledHeight();
        float[] o = affScratch;
        gui(mv, pj, 0f, 0f, sw, sh, o, 0);
        gui(mv, pj, 1f, 0f, sw, sh, o, 2);
        gui(mv, pj, 0f, 1f, sw, sh, o, 4);
        aff4 = o[0];
        aff5 = o[1];
        aff0 = o[2] - o[0];
        aff1 = o[3] - o[1];
        aff2 = o[4] - o[0];
        aff3 = o[5] - o[1];
    }

    private static net.minecraft.client.gui.ScaledResolution scaledRes;
    private static int scaledW;
    private static int scaledH;
    private static int scaledFactor;
    private static final float[] affScratch = new float[6];

    /** Object-space (x, y) through modelview and projection into scaled GUI coordinates. */
    private static void gui(float[] mv, float[] pj, float x, float y, float sw, float sh, float[] out, int at) {
        float px = mv[0] * x + mv[4] * y + mv[12];
        float py = mv[1] * x + mv[5] * y + mv[13];
        float nx = pj[0] * px + pj[4] * py + pj[12];
        float ny = pj[1] * px + pj[5] * py + pj[13];
        out[at] = (nx + 1f) * 0.5f * sw;
        out[at + 1] = (1f - ny) * 0.5f * sh;
    }

    /** Queues one glyph. {@code packed} matches {@link TextPipeline#glyph};
     * {@code rgba} packs r in bits 0..7 through a in bits 24..31. */
    public static void glyph(int packed, float x, float y, int rgba) {
        if (logging()) {
            // Consecutive glyphs share one growing array instead of one
            // captured lambda each (the largest allocation site left on the
            // client thread: a HUD is thousands of glyphs per redraw).
            int last = recording.size() - 1;
            GlyphRun run = last >= 0 && recording.get(last) == glyphRun ? glyphRun : null;
            if (run == null) {
                run = glyphRun = new GlyphRun();
                recording.add(run);
            }
            run.add(packed, x, y, rgba);
        }
        TextPipeline target = pipeline;
        if (target == null) {
            return;
        }
        if ((packed & TextPipeline.ASCII_FLAG << 16) == 0) {
            int page = (packed & 0xffff) >> 8;
            if ((pagesLoaded[page >> 6] & 1L << (page & 63)) == 0) {
                if (!JavaFont.uploadUnicodePage(target, page)) {
                    // Missing pages are missing glyphs in vanilla too: the
                    // bounds byte is zero and nothing renders.
                    return;
                }
                pagesLoaded[page >> 6] |= 1L << (page & 63);
            }
        }
        op(0, target.glyphCount());
        target.glyph(x, y, packed, rgba, aff0, aff1, aff2, aff3, aff4, aff5);
        glyphsThisFrame++;
    }

    /** Vanilla ARGB to the pipeline's r-in-low-byte packing. */
    private static int packArgb(int argb) {
        return (argb & 0xff00ff00) | (argb & 0xff) << 16 | argb >>> 16 & 0xff;
    }

    /** Queues one untextured solid rect in the current transform, in vanilla's
     * ARGB color format — strike/underline lines and {@code Gui.drawRect}. */
    public static void rect(float x0, float y0, float x1, float y1, int argb) {
        rectGradient(x0, y0, x1, y1, argb, argb);
    }

    /** Queues one vertical-gradient rect: {@code argbTop} at the top edge,
     * {@code argbBottom} at the bottom — {@code Gui.drawGradientRect}. */
    public static void rectGradient(float x0, float y0, float x1, float y1, int argbTop, int argbBottom) {
        if (logging()) {
            recording.add(() -> rectGradient(x0, y0, x1, y1, argbTop, argbBottom));
        }
        com.rustvulkan.javagpu.RectPipeline target = rects;
        if (target == null) {
            return;
        }
        op(1, target.rectCount());
        target.rect(x0, y0, x1, y1, packArgb(argbTop), packArgb(argbBottom), aff0, aff1, aff2, aff3, aff4, aff5);
    }

    /** Queues one textured rect in the current transform — the
     * {@code Gui.drawTexturedModalRect} family. {@code glTexture} is the GL id
     * bound for the draw; pixels capture lazily on first use while the binding
     * still holds. UVs are normalized; the modulation is the current fixed-
     * function color, which {@code GuiCapture.imColorValues} already tracks. */
    public static void texturedRect(int glTexture, float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1) {
        if (logging()) {
            recording.add(() -> texturedRect(glTexture, x0, y0, x1, y1, u0, v0, u1, v1));
            usesTexture(glTexture);
        }
        com.rustvulkan.javagpu.TexturedRectPipeline target = texRects;
        if (target == null || glTexture == 0) {
            return;
        }
        float[] color = GuiCapture.imColorValues();
        int rgba = (int) (color[0] * 255f + 0.5f) & 0xff
                | ((int) (color[1] * 255f + 0.5f) & 0xff) << 8
                | ((int) (color[2] * 255f + 0.5f) & 0xff) << 16
                | ((int) (color[3] * 255f + 0.5f) & 0xff) << 24;
        op(2, target.rectCount(), glTexture);
        target.rect(x0, y0, x1, y1, u0, v0, u1, v1, rgba, aff0, aff1, aff2, aff3, aff4, aff5);
    }

    /** Full modelview rows for item quads — item rotations are 3D, so x' and
     * y' mix z in and the 2D affine extraction can't express them. */
    private static final float[] rx = new float[4];
    private static final float[] ry = new float[4];
    private static final float[] rz = new float[4];

    /** Snapshots the current modelview's screen-x/y rows for the quads of one
     * item draw. GL column-major: x' = m0·x + m4·y + m8·z + m12. The z row
     * feeds the item pipeline's depth ordering — faces of one 3D item overlap
     * in screen space and must composite by depth, not emission order. */
    public static void setItemTransform(float[] mv) {
        if (logging()) {
            float[] mvc = mv.clone();
            recording.add(() -> setItemTransform(mvc));
        }
        rx[0] = mv[0];
        rx[1] = mv[4];
        rx[2] = mv[8];
        rx[3] = mv[12];
        ry[0] = mv[1];
        ry[1] = mv[5];
        ry[2] = mv[9];
        ry[3] = mv[13];
        rz[0] = mv[2];
        rz[1] = mv[6];
        rz[2] = mv[10];
        rz[3] = mv[14];
    }

    /** Queues one item quad: {@code converted32} is the stride-32
     * {@code ItemModels.convert} output; {@code argb} is the quad's color in
     * vanilla ARGB (the renderQuadColor argument). {@code lit} is the
     * GL_LIGHTING state at emission — gui3d items shade directionally. */
    public static void itemQuad(int glTexture, float[] converted32, int argb, boolean lit, int stateKey,
            int alphaFunc, float alphaRef) {
        if (logging()) {
            float[] quad = converted32.clone();
            recording.add(() -> itemQuad(glTexture, quad, argb, lit, stateKey, alphaFunc, alphaRef));
            usesTexture(glTexture);
        }
        com.rustvulkan.javagpu.ItemPipeline target = items;
        if (target == null || glTexture == 0) {
            return;
        }
        op(3, target.quadCount(), glTexture);
        target.quad(converted32, rx, ry, rz, packArgb(argb), lit, stateKey, alphaFunc, alphaRef);
    }

    /** Residual tessellator floor: canonicalizes the draw's vertices into
     * pos3 uv2 color-packed stride-6 floats and queues one mesh instance.
     * {@code elements} is the capture's 4-ints-per-element table
     * (usage+index·256, type ordinal, count, byte offset). Fixed-function
     * semantics: a format with vertex colors ignores the current color
     * entirely (modulation forced white); without them every vertex is white
     * and the modulation — the fixed-function color, packed r in bits 0..7 —
     * carries it. Only quads and triangles convert; strips/lines would need
     * their own expansion and are rare enough in GUI scope to skip for now.
     * {@code mv}/{@code pj} are the draw's GL column-major modelview and
     * projection — mods reconfigure both for their own content, so the floor
     * replicates the full composition instead of assuming vanilla's ortho. */
    public static void mesh(int glTexture, java.nio.ByteBuffer data, int vertexCount, int stride,
            int[] elements, int elementEntries, int drawMode, int modulateRgba,
            float[] mv, float[] pj, boolean scissored, int sx, int sy, int sw, int sh,
            int vx, int vy, int vw, int vh, int glFlags, int depthFunc, int alphaFunc, float alphaRef,
            int bf0, int bf1, int bf2, int bf3, int tex1) {
        if (logging()) {
            // Heap copy: mesh() only reads it back with getFloat/getInt, and a
            // direct copy per recorded mesh per redraw exhausts the direct budget.
            // Only the vertices this call reads: callers hand over shared
            // multi-megabyte buffers, and copying them whole per redraw ran
            // the heap out.
            // mesh() reads vertex v at absolute offset v * stride (the buffer's
            // position is ignored), so the copy starts at offset 0 as well.
            int bytes = (int) Math.min(data.limit(), (long) vertexCount * stride);
            java.nio.ByteBuffer copy = java.nio.ByteBuffer.allocate(bytes).order(data.order());
            java.nio.ByteBuffer src = data.duplicate();
            src.position(0).limit(bytes);
            copy.put(src).flip();
            int[] el = elements == null ? null : elements.clone();
            float[] mvc = mv == null ? null : mv.clone();
            float[] pjc = pj == null ? null : pj.clone();
            float[] tmc = tex1 != 0 ? com.rustvulkan.gl.GlState.textureMatrix(1).clone() : null;
            usesTexture(glTexture);
            usesTexture(tex1);
            int vc = vertexCount;
            int mode = drawMode;
            recording.add(() -> {
                replayTexMatrix = tmc;
                mesh(glTexture, copy.duplicate(), vc, stride, el, elementEntries, mode, modulateRgba,
                        mvc, pjc, scissored, sx, sy, sw, sh, vx, vy, vw, vh, glFlags, depthFunc, alphaFunc, alphaRef,
                        bf0, bf1, bf2, bf3, tex1);
            });
        }
        int meshStart = meshInto(meshes, glTexture, data, vertexCount, stride, elements, elementEntries, drawMode,
                modulateRgba, mv, pj, scissored, sx, sy, sw, sh, vx, vy, vw, vh, glFlags, depthFunc, alphaFunc,
                alphaRef, bf0, bf1, bf2, bf3, tex1, false);
        if (meshStart >= 0) {
            op(4, meshStart, glTexture, tex1);
        }
    }

    /** Canonicalizes one tessellator/immediate-mode draw into {@code target}'s
     * batch under the given fixed-function state. Returns the mesh's index in
     * the batch, or -1 when nothing was added (unsupported mode or format, a
     * full batch). Shared by the GUI op stream and the world mesh floor. */
    static int meshInto(com.rustvulkan.javagpu.MeshPipeline target, int glTexture, java.nio.ByteBuffer data,
            int vertexCount, int stride,
            int[] elements, int elementEntries, int drawMode, int modulateRgba,
            float[] mv, float[] pj, boolean scissored, int sx, int sy, int sw, int sh,
            int vx, int vy, int vw, int vh, int glFlags, int depthFunc, int alphaFunc, float alphaRef,
            int bf0, int bf1, int bf2, int bf3, int tex1, boolean lighting) {
        if (target == null || vertexCount <= 0) {
            return -1;
        }
        boolean lines = drawMode >= 1 && drawMode <= 3;
        if (drawMode != 7 && drawMode != 4 && drawMode != 5 && drawMode != 6 && !lines) {
            meshSkipped++;
            return -1;
        }
        if (lines ? vertexCount < 2 : drawMode == 7 && vertexCount < 4 || drawMode != 7 && vertexCount < 3) {
            return -1;
        }
        int normalOff = -1;
        int normalType = -1;
        int posOff = -1;
        int uvOff = -1;
        int colorOff = -1;
        int colorType = -1;
        int uv1Off = -1;
        int uv1Type = -1;
        for (int i = 0; i + 3 < elementEntries && i + 3 < elements.length; i += 4) {
            int usage = elements[i] & 0xff;
            int index = (elements[i] >> 8) & 0xff;
            int type = elements[i + 1];
            int count = elements[i + 2];
            int offset = elements[i + 3];
            if (usage == 0 && type == 0 && count >= 3) {
                posOff = offset;
            } else if (usage == 3 && index == 0 && type == 0 && count >= 2) {
                uvOff = offset;
            } else if (usage == 3 && index == 1 && count >= 2) {
                // Unit-1 texture coords — vanilla's lightmap element is
                // SHORT2; mod formats can carry floats. Read raw, texture
                // matrix applied below, exactly like fixed-function
                // multitexturing.
                uv1Off = offset;
                uv1Type = type;
            } else if (usage == 1 && count >= 3 && (type == 2 || type == 0)) {
                // Normals: signed bytes in tessellator formats, floats in the
                // immediate-mode layout.
                normalOff = offset;
                normalType = type;
            } else if (usage == 2 && count >= 4 && (type == 1 || type == 0)) {
                // Ubyte4 in tessellator formats, float4 in the immediate-mode
                // layout — the conversion branches on colorType below.
                colorOff = offset;
                colorType = type;
            }
        }
        if (posOff < 0) {
            meshSkipped++;
            return -1;
        }
        // GL's vertex-color-wins rule: vertex-colored formats ignore the
        // fixed-function color entirely.
        int modulation = colorOff >= 0 ? 0xffffffff : modulateRgba;
        if (meshScratch.length < vertexCount * 9) {
            meshScratch = new float[Math.max(vertexCount * 9, meshScratch.length * 2)];
        }
        float[] scratch = meshScratch;
        java.nio.ByteBuffer src = data.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        // Unit-1 texture matrix, applied CPU-side per vertex: GL transforms
        // texture coordinates by the unit's matrix before rasterization, so
        // the shader receives final coordinates. Column-major, z=0, w=1.
        float[] tm = tex1 != 0 && uv1Off >= 0
                ? (replaying ? replayTexMatrix : com.rustvulkan.gl.GlState.textureMatrix(1)) : null;
        // A format without unit-1 coordinates still samples an enabled unit 1:
        // fixed-function uses the current texture coordinate, which for the
        // lightmap is what setLightmapTextureCoords last set (entity renderers
        // light whole draws this way: arrows, orbs, item frames).
        boolean constantUv1 = tex1 != 0 && uv1Off < 0;
        float constantU1 = 0.0F;
        float constantV1 = 0.0F;
        if (constantUv1) {
            float[] m = replaying && replayTexMatrix != null ? replayTexMatrix
                    : com.rustvulkan.gl.GlState.textureMatrix(1);
            float u1 = net.minecraft.client.renderer.OpenGlHelper.lastBrightnessX;
            float v1 = net.minecraft.client.renderer.OpenGlHelper.lastBrightnessY;
            constantU1 = m[0] * u1 + m[4] * v1 + m[12];
            constantV1 = m[1] * u1 + m[5] * v1 + m[13];
        }
        // Fixed-function lighting, per vertex like GL computes it: scene
        // ambient plus, for every enabled light, its ambient and its diffuse
        // scaled by max(n.L, 0), all modulating the vertex colour (vanilla
        // keeps GL_COLOR_MATERIAL on). Light positions are stored in eye
        // space; the normal goes through the modelview and is renormalised
        // (GL_RESCALE_NORMAL). Lit draws without a normal array are left unlit.
        boolean lit = lighting && (glFlags & 16) != 0 && normalOff >= 0;
        int lightCount = 0;
        if (lit) {
            float[] ambient = com.rustvulkan.gl.GlState.lightModelAmbient();
            LIGHT_AMBIENT[0] = ambient[0];
            LIGHT_AMBIENT[1] = ambient[1];
            LIGHT_AMBIENT[2] = ambient[2];
            for (int l = 0; l < 8; l++) {
                if (!com.rustvulkan.gl.GlState.lightEnabled(l)) {
                    continue;
                }
                float[] position = com.rustvulkan.gl.GlState.lightPosition(l);
                float length = (float) Math.sqrt(position[0] * position[0] + position[1] * position[1]
                        + position[2] * position[2]);
                if (!(length > 0.0F)) {
                    continue;
                }
                float[] lightAmbient = com.rustvulkan.gl.GlState.lightAmbient(l);
                float[] diffuse = com.rustvulkan.gl.GlState.lightDiffuse(l);
                for (int i = 0; i < 3; i++) {
                    LIGHT_AMBIENT[i] += lightAmbient[i];
                    LIGHT_DIRECTION[lightCount * 3 + i] = position[i] / length;
                    LIGHT_DIFFUSE[lightCount * 3 + i] = diffuse[i];
                }
                lightCount++;
            }
        }
        boolean generated = lighting && TexGen.active();
        float[] tm0 = generated ? com.rustvulkan.gl.GlState.textureMatrix(0) : null;
        for (int v = 0; v < vertexCount; v++) {
            int base = v * stride;
            int o = v * 9;
            scratch[o + 6] = constantU1;
            scratch[o + 7] = constantV1;
            scratch[o + 8] = 1.0F;
            scratch[o] = src.getFloat(base + posOff);
            scratch[o + 1] = src.getFloat(base + posOff + 4);
            scratch[o + 2] = src.getFloat(base + posOff + 8);
            if (uvOff >= 0) {
                scratch[o + 3] = src.getFloat(base + uvOff);
                scratch[o + 4] = src.getFloat(base + uvOff + 4);
            }
            if (generated) {
                // Generated texture coordinates (glTexGen), then the unit's
                // texture matrix; q stays separate so the divide happens per
                // fragment, as projective texturing needs.
                TexGen.coordinate(scratch[o], scratch[o + 1], scratch[o + 2], mv, GENERATED);
                float gs = GENERATED[0];
                float gt = GENERATED[1];
                float gr = GENERATED[2];
                float gq = GENERATED[3];
                scratch[o + 3] = tm0[0] * gs + tm0[4] * gt + tm0[8] * gr + tm0[12] * gq;
                scratch[o + 4] = tm0[1] * gs + tm0[5] * gt + tm0[9] * gr + tm0[13] * gq;
                scratch[o + 8] = tm0[3] * gs + tm0[7] * gt + tm0[11] * gr + tm0[15] * gq;
            }
            if (tm != null) {
                float u1;
                float v1;
                if (uv1Type == 0) {
                    u1 = src.getFloat(base + uv1Off);
                    v1 = src.getFloat(base + uv1Off + 4);
                } else if (uv1Type == 3) {
                    u1 = src.getShort(base + uv1Off) & 0xffff;
                    v1 = src.getShort(base + uv1Off + 2) & 0xffff;
                } else {
                    u1 = src.getShort(base + uv1Off);
                    v1 = src.getShort(base + uv1Off + 2);
                }
                scratch[o + 6] = tm[0] * u1 + tm[4] * v1 + tm[12];
                scratch[o + 7] = tm[1] * u1 + tm[5] * v1 + tm[13];
            }
            int packed = 0xffffffff;
            if (colorOff >= 0) {
                if (colorType == 1) {
                    int r = src.get(base + colorOff) & 0xff;
                    int g = src.get(base + colorOff + 1) & 0xff;
                    int b = src.get(base + colorOff + 2) & 0xff;
                    int a = src.get(base + colorOff + 3) & 0xff;
                    packed = r | g << 8 | b << 16 | a << 24;
                } else {
                    // Immediate-mode float colors: clamp into the packed byte
                    // range — GL clamps fixed-function colors at rasterization.
                    int r = (int) (Math.min(1f, Math.max(0f, src.getFloat(base + colorOff))) * 255f + 0.5f);
                    int g = (int) (Math.min(1f, Math.max(0f, src.getFloat(base + colorOff + 4))) * 255f + 0.5f);
                    int b = (int) (Math.min(1f, Math.max(0f, src.getFloat(base + colorOff + 8))) * 255f + 0.5f);
                    int a = (int) (Math.min(1f, Math.max(0f, src.getFloat(base + colorOff + 12))) * 255f + 0.5f);
                    packed = r | g << 8 | b << 16 | a << 24;
                }
            }
            if (lit) {
                float nx;
                float ny;
                float nz;
                if (normalType == 2) {
                    nx = src.get(base + normalOff) / 127.0F;
                    ny = src.get(base + normalOff + 1) / 127.0F;
                    nz = src.get(base + normalOff + 2) / 127.0F;
                } else {
                    nx = src.getFloat(base + normalOff);
                    ny = src.getFloat(base + normalOff + 4);
                    nz = src.getFloat(base + normalOff + 8);
                }
                float ex = mv[0] * nx + mv[4] * ny + mv[8] * nz;
                float ey = mv[1] * nx + mv[5] * ny + mv[9] * nz;
                float ez = mv[2] * nx + mv[6] * ny + mv[10] * nz;
                float length = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
                if (length > 0.0F) {
                    ex /= length;
                    ey /= length;
                    ez /= length;
                }
                float r = LIGHT_AMBIENT[0];
                float g = LIGHT_AMBIENT[1];
                float b = LIGHT_AMBIENT[2];
                for (int l = 0; l < lightCount; l++) {
                    float d = ex * LIGHT_DIRECTION[l * 3] + ey * LIGHT_DIRECTION[l * 3 + 1]
                            + ez * LIGHT_DIRECTION[l * 3 + 2];
                    if (d > 0.0F) {
                        r += d * LIGHT_DIFFUSE[l * 3];
                        g += d * LIGHT_DIFFUSE[l * 3 + 1];
                        b += d * LIGHT_DIFFUSE[l * 3 + 2];
                    }
                }
                packed = (int) ((packed & 0xff) * Math.min(1.0F, r))
                        | (int) ((packed >> 8 & 0xff) * Math.min(1.0F, g)) << 8
                        | (int) ((packed >> 16 & 0xff) * Math.min(1.0F, b)) << 16
                        | packed & 0xff000000;
            }
            scratch[o + 5] = Float.intBitsToFloat(packed);
        }
        // mvp = projection · modelview, GL column-major: element (row r,
        // col c) at index c·4+r — (P·M)(r,c) = Σₖ P(r,k)·M(k,c).
        float[] mvp = mvpScratch;
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                mvp[c * 4 + r] = pj[r] * mv[c * 4] + pj[4 + r] * mv[c * 4 + 1]
                        + pj[8 + r] * mv[c * 4 + 2] + pj[12 + r] * mv[c * 4 + 3];
            }
        }
        if (lines) {
            // GL lines have a width in pixels, which no triangle pipeline has:
            // each segment becomes a screen-space quad. Endpoints are projected
            // here (clipped to the near side first: a segment crossing the eye
            // plane has no finite projection), widened across their screen
            // direction, and drawn with positions that are already NDC.
            int segments = drawMode == 1 ? vertexCount / 2 : drawMode == 2 ? vertexCount : vertexCount - 1;
            if (stripScratch.length < segments * 36) {
                stripScratch = new float[Math.max(segments * 36, stripScratch.length * 2)];
            }
            float halfWidth = Math.max(GuiCapture.lineWidthValue(), 1.0F) * 0.5F;
            float pixelsX = Math.max(vw, 1) * 0.5F;
            float pixelsY = Math.max(vh, 1) * 0.5F;
            int quads = 0;
            for (int s = 0; s < segments; s++) {
                int a = drawMode == 1 ? s * 2 : s;
                int b = drawMode == 1 ? s * 2 + 1 : (s + 1) % vertexCount;
                float ax = scratch[a * 9];
                float ay = scratch[a * 9 + 1];
                float az = scratch[a * 9 + 2];
                float bx = scratch[b * 9];
                float by = scratch[b * 9 + 1];
                float bz = scratch[b * 9 + 2];
                float acx = mvp[0] * ax + mvp[4] * ay + mvp[8] * az + mvp[12];
                float acy = mvp[1] * ax + mvp[5] * ay + mvp[9] * az + mvp[13];
                float acz = mvp[2] * ax + mvp[6] * ay + mvp[10] * az + mvp[14];
                float acw = mvp[3] * ax + mvp[7] * ay + mvp[11] * az + mvp[15];
                float bcx = mvp[0] * bx + mvp[4] * by + mvp[8] * bz + mvp[12];
                float bcy = mvp[1] * bx + mvp[5] * by + mvp[9] * bz + mvp[13];
                float bcz = mvp[2] * bx + mvp[6] * by + mvp[10] * bz + mvp[14];
                float bcw = mvp[3] * bx + mvp[7] * by + mvp[11] * bz + mvp[15];
                float near = 1.0e-4F;
                if (acw < near && bcw < near) {
                    continue;
                }
                if (acw < near) {
                    float t = (near - acw) / (bcw - acw);
                    acx += (bcx - acx) * t;
                    acy += (bcy - acy) * t;
                    acz += (bcz - acz) * t;
                    acw = near;
                } else if (bcw < near) {
                    float t = (near - bcw) / (acw - bcw);
                    bcx += (acx - bcx) * t;
                    bcy += (acy - bcy) * t;
                    bcz += (acz - bcz) * t;
                    bcw = near;
                }
                float anx = acx / acw;
                float any = acy / acw;
                float bnx = bcx / bcw;
                float bny = bcy / bcw;
                float dx = (bnx - anx) * pixelsX;
                float dy = (bny - any) * pixelsY;
                float length = (float) Math.sqrt(dx * dx + dy * dy);
                if (!(length > 0.0F)) {
                    continue;
                }
                float ox = -dy / length * halfWidth / pixelsX;
                float oy = dx / length * halfWidth / pixelsY;
                int q = quads * 36;
                for (int corner = 0; corner < 4; corner++) {
                    boolean atA = corner == 0 || corner == 3;
                    float side = corner < 2 ? -1.0F : 1.0F;
                    int from = (atA ? a : b) * 9;
                    int at = q + corner * 9;
                    stripScratch[at] = (atA ? anx : bnx) + ox * side;
                    stripScratch[at + 1] = (atA ? any : bny) + oy * side;
                    stripScratch[at + 2] = atA ? acz / acw : bcz / bcw;
                    stripScratch[at + 3] = scratch[from + 3];
                    stripScratch[at + 4] = scratch[from + 4];
                    stripScratch[at + 5] = scratch[from + 5];
                    stripScratch[at + 6] = scratch[from + 6];
                    stripScratch[at + 7] = scratch[from + 7];
                    stripScratch[at + 8] = scratch[from + 8];
                }
                quads++;
            }
            if (quads == 0) {
                return -1;
            }
            scratch = stripScratch;
            vertexCount = quads * 4;
            drawMode = 7;
            java.util.Arrays.fill(mvp, 0.0F);
            mvp[0] = mvp[5] = mvp[10] = mvp[15] = 1.0F;
        }
        if (drawMode == 5 || drawMode == 6) {
            // Strips and fans (vanilla's glyph quads are triangle strips) expand
            // to a triangle list; strip winding alternates per triangle.
            int triangles = vertexCount - 2;
            if (stripScratch.length < triangles * 27) {
                stripScratch = new float[Math.max(triangles * 27, stripScratch.length * 2)];
            }
            for (int t = 0; t < triangles; t++) {
                int a = drawMode == 6 ? 0 : t;
                int b = drawMode == 6 ? t + 1 : t + 1 + (t & 1);
                int c = drawMode == 6 ? t + 2 : t + 2 - (t & 1);
                System.arraycopy(scratch, a * 9, stripScratch, t * 27, 9);
                System.arraycopy(scratch, b * 9, stripScratch, t * 27 + 9, 9);
                System.arraycopy(scratch, c * 9, stripScratch, t * 27 + 18, 9);
            }
            scratch = stripScratch;
            vertexCount = triangles * 3;
            drawMode = 4;
        }
        int meshStart = target.meshCount();
        // Depth-state key for the pipeline variants: ordinal(GL func - 0x200)
        // in bits 0-2, write bit 3, test bit 4. GL_DEPTH_TEST is flag bit 2,
        // depth-write bit 4; test off means the depth-off pipeline either way.
        int depthKey = 0;
        if ((glFlags & 2) != 0) {
            int func = depthFunc >= 0x200 && depthFunc <= 0x207 ? depthFunc : 0x203;
            depthKey = (func - 0x200) | 16 | ((glFlags & 4) != 0 ? 8 : 0);
        }
        // Alpha test: flag bit 32; ALWAYS (519) is a no-op — save the shader work.
        int alphaFuncOut = (glFlags & 32) != 0 && alphaFunc != 519 ? alphaFunc : 0;
        // Blend key: 4-bit factor ordinals (GL enum mapping below) in bits
        // 0-15, blend-off bit 16, the color-mask-off bits (glFlags 9-12) in
        // bits 17-20. Bit 8 of glFlags is GL_BLEND's enable.
        int blendKey = blendOrdinal(bf0) | blendOrdinal(bf1) << 4 | blendOrdinal(bf2) << 8
                | blendOrdinal(bf3) << 12
                | ((glFlags & 8) == 0 ? 1 << 16 : 0)
                | (((glFlags >> 9) & 0xf) << 17);
        // The op is recorded only for an accepted mesh: a full batch rejects it,
        // and an op past the batch would index beyond the pipeline's arrays.
        if (target.mesh(scratch, vertexCount, mvp, modulation, drawMode, scissored, sx, sy, sw, sh,
                true, vx, vy, vw, vh, depthKey, blendKey, alphaFuncOut, alphaRef,
                // World meshes fog like GL would; widened lines are already
                // in NDC, where clip w no longer carries the eye depth.
                !lighting || lines || (glFlags & EntityDrawState.FOG) == 0 ? 0 : FogCapture.black() ? 2 : 1)) {
            return meshStart;
        }
        meshSkipped++;
        return -1;
    }

    /** Combined pipeline-variant key for the mesh floor and the item
     * pipeline: depth ordinal/write/test in bits 0-4, blend factor ordinals
     * in bits 5-20, blend-off bit 21. */
    public static int pipelineStateKey(int glFlags, int depthFunc, int bf0, int bf1, int bf2, int bf3) {
        int depthKey = 0;
        if ((glFlags & 2) != 0) {
            int func = depthFunc >= 0x200 && depthFunc <= 0x207 ? depthFunc : 0x203;
            depthKey = (func - 0x200) | 16 | ((glFlags & 4) != 0 ? 8 : 0);
        }
        int blendKey = blendOrdinal(bf0) | blendOrdinal(bf1) << 4 | blendOrdinal(bf2) << 8
                | blendOrdinal(bf3) << 12
                | ((glFlags & 8) == 0 ? 1 << 16 : 0)
                | (((glFlags >> 9) & 0xf) << 17);
        return depthKey | blendKey << 5;
    }

    /** 4-bit ordinal for a GL blend factor: 0/1 = ZERO/ONE, 2-10 = the
     * 0x300-0x308 family, 11-14 = the constant family, 15 unknown. */
    private static int blendOrdinal(int gl) {
        if (gl == 0) {
            return 0;
        }
        if (gl == 1) {
            return 1;
        }
        if (gl >= 0x300 && gl <= 0x308) {
            return gl - 0x300 + 2;
        }
        if (gl >= 0x8001 && gl <= 0x8004) {
            return gl - 0x8001 + 11;
        }
        return 15;
    }

    private static final float[] mvpScratch = new float[16];
    private static final float[] GENERATED = new float[4];
    private static final float[] LIGHT_AMBIENT = new float[3];
    private static final float[] LIGHT_DIRECTION = new float[24];
    private static final float[] LIGHT_DIFFUSE = new float[24];
    private static float[] stripScratch = new float[768];

    /** Scratch for canonical mesh conversion; grows, never shrinks. */
    private static float[] meshScratch = new float[1536];
    /** Bounded visibility for draws the floor can't represent yet. */
    private static int meshSkipped;

    /** Count of mesh draws skipped for unsupported modes/formats — surfaced
     * in the probe's periodic summary, never per occurrence. */
    public static int meshSkipped() {
        return meshSkipped;
    }
}
