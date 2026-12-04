/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.gl;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * Java-side mirror of every fixed-function value the capture records carry. {@link GlStream}
 * wrappers feed it as the calls happen; {@link #resync()} re-reads the real driver once per
 * frame at render-tick start so drift from uncovered calls (GLU internals, reflection) is
 * bounded to one frame. {@link #verify()} compares the mirror with the real driver at frame
 * end and logs the first mismatched fields — the same role the Rust-side {@code gl_state}
 * mirror plays for the draw-state block. Both are pinned to real-state equivalence: once
 * suppression elides driver calls ({@link GlStream#driverStale()}) the mirror becomes the
 * logical truth, resync stops entirely and verify only compares the never-elided fields
 * (active unit, bindings, viewport) that readback paths still depend on.
 *
 * <p>Owner thread only: state calls off the client thread (splash, loaders) never reach it.
 * Matrices are column-major float[16] like GL's; texture state is tracked for four units,
 * everything vanilla uses (0, 1, 2 plus one spare).
 */
public final class GlMirror {

    private GlMirror() {
    }

    /** The tag-19/40 draw-state block, same 16 words {@code EntityDrawState} writes:
     * flags, depthFunc, blend[6], alphaFunc, alphaRef, blendColor[4], polygonOffset[2]. */
    public static final int[] STATE = new int[16];

    // Extra enables not in the wire flags.
    public static boolean scissorTest;
    public static boolean stencilTest;
    public static boolean normalize;
    public static boolean rescaleNormal;
    public static boolean colorMaterial;
    public static final boolean[] lightEnabled = new boolean[8];
    public static int shadeModel = GL11.GL_SMOOTH;

    /** Requested blend factors — kept next to STATE so a live color-logic override can
     * substitute its own words without losing the real values. */
    private static final int[] BLEND = { GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA };

    /** Mirrored {@code glLogicOp} + {@code GL_COLOR_LOGIC_OP} enable. wgpu has no logic
     * ops; while OR_REVERSE is live STATE carries a ONE_MINUS_DST_COLOR/ZERO blend
     * (dst' = src·(1−dst)) — exact inversion for a white source (the common mod usage)
     * and a darkening invert for vanilla's blue text-field selection. */
    public static int logicOp;
    public static boolean logicEnabled;

    /** Texture units mirrored: vanilla touches 0..2. */
    public static final int UNITS = 4;
    /** Bumped by every mirror mutation: an unchanged value means every field the
     * capture paths read is unchanged too (state-record reuse keys on it). */
    public static long version;
    /** Like {@link #version} but ignores matrix-stack ops: capture state that
     * doesn't depend on transforms (materials) keys on it. */
    public static long stateVersion;
    /** Bumped by projection and texture matrix changes only: with {@link #stateVersion}
     * it covers everything in a GUI state block but the per-draw modelview. */
    public static long matrixVersion;
    /** Bumped only by changes to a GL_TEXTURE matrix stack. Entity material reuse uses
     * it as a cheap validity key instead of comparing sixteen matrix floats per pose. */
    public static long textureMatrixVersion;
    /** Bumped by texture-environment changes. Entity material reuse uses it as a cheap
     * validity key for the lightmap-unit overlay colour instead of comparing it per pose. */
    public static long texEnvVersion;
    /** Bumped by every transform-free mutation except the hot setters (enables,
     * blend/depth/alpha/cull/colour-mask/logic), whose values {@link #hotSnapshot}
     * captures instead: GUI draws toggle those around every item and land back on
     * the same state, which a version can't see. */
    public static long coldVersion;
    /** Length of {@link #hotSnapshot}'s output. */
    public static final int HOT_LEN = 16 + 6 + GlMirror.UNITS + 8;

    /** The cold-mutation bump {@link GlObjects} mutators perform — every object
     * change is transform-free and non-hot, so all three counters move. In stub
     * mode the block's own versions cover it; these write dormant counters. */
    public static void bumpCold() {
        version++;
        stateVersion++;
        coldVersion++;
    }

    /** The values the hot setters change: the draw-state block, the boolean caps and
     * the per-unit texture and per-light enables. */
    public static void hotSnapshot(int[] out) {
        System.arraycopy(STATE, 0, out, 0, 16);
        int i = 16;
        out[i++] = scissorTest ? 1 : 0;
        out[i++] = stencilTest ? 1 : 0;
        out[i++] = normalize ? 1 : 0;
        out[i++] = rescaleNormal ? 1 : 0;
        out[i++] = colorMaterial ? 1 : 0;
        out[i++] = logicEnabled ? 1 : 0;
        for (int u = 0; u < UNITS; u++) {
            out[i++] = texture2d[u] ? 1 : 0;
        }
        for (int l = 0; l < 8; l++) {
            out[i++] = lightEnabled[l] ? 1 : 0;
        }
    }
    public static int activeUnit;
    public static final int[] boundTexture = new int[UNITS];
    public static final boolean[] texture2d = new boolean[UNITS];
    /** Current texture coordinates per unit (glTexCoord targets unit 0). */
    public static final float[][] texCoord = new float[UNITS][4];
    public static final int[] texEnvMode = new int[UNITS];
    public static final int[] texEnvCombineRgb = new int[UNITS];
    public static final float[][] texEnvColor = new float[UNITS][4];
    /** Every texenv pname set on a unit (ints, or float-bits for the scale pnames) —
     * {@code writeStage}'s combine block reads these instead of glGetTexEnv.
     * The common pnames live in a dense per-unit slot table ({@link #texEnvSlot})
     * so the per-draw probes cost a mask test instead of a hash lookup; the map
     * only carries exotic pnames mods might set. */
    public static final java.util.HashMap<Integer, Integer>[] texEnvParams = new java.util.HashMap[UNITS];
    private static final int[][] texEnvDense = new int[UNITS][27];
    private static final int[] texEnvDenseMask = new int[UNITS];

    static {
        for (int u = 0; u < UNITS; u++) {
            texEnvParams[u] = new java.util.HashMap<>();
        }
    }

    /** Dense slot for the fixed texenv pname set, or -1 for anything else. The
     * source/operand pnames are the contiguous GL ranges 0x8580-0x858A and
     * 0x8590-0x859A; the rest are one-offs. */
    private static int texEnvSlot(int pname) {
        if (pname >= 0x8580 && pname <= 0x858A) {
            return pname - 0x8580;
        }
        if (pname >= 0x8590 && pname <= 0x859A) {
            return 11 + pname - 0x8590;
        }
        return switch (pname) {
            case GL11.GL_TEXTURE_ENV_MODE -> 22;
            case GL13.GL_COMBINE_RGB -> 23;
            case GL13.GL_COMBINE_ALPHA -> 24;
            case GL13.GL_RGB_SCALE -> 25;
            case GL13.GL_ALPHA_SCALE -> 26;
            default -> -1;
        };
    }

    public static int texEnvInt(int unit, int pname, int def) {
        int slot = texEnvSlot(pname);
        if (slot >= 0) {
            return (texEnvDenseMask[unit] & (1 << slot)) != 0 ? texEnvDense[unit][slot] : def;
        }
        Integer v = texEnvParams[unit].get(pname);
        return v == null ? def : v;
    }

    public static float texEnvFloat(int unit, int pname, float def) {
        int slot = texEnvSlot(pname);
        if (slot >= 0) {
            return (texEnvDenseMask[unit] & (1 << slot)) != 0 ? Float.intBitsToFloat(texEnvDense[unit][slot]) : def;
        }
        Integer v = texEnvParams[unit].get(pname);
        return v == null ? def : Float.intBitsToFloat(v);
    }

    private static void texEnvPut(int unit, int pname, int bits) {
        int slot = texEnvSlot(pname);
        if (slot >= 0) {
            texEnvDense[unit][slot] = bits;
            texEnvDenseMask[unit] |= 1 << slot;
        } else {
            texEnvParams[unit].put(pname, bits);
        }
    }

    // Matrices: per-mode stacks, texture stack per unit. Depth 32 matches GL's minimum.
    public static int matrixMode = GL11.GL_MODELVIEW;
    private static final float[][] MV = new float[32][16];
    private static final float[][] PJ = new float[32][16];
    private static final float[][][] TEX = new float[UNITS][32][16];
    private static int mvDepth, pjDepth;
    private static final int[] texDepth = new int[UNITS];

    public static final int[] scissorBox = new int[4];
    public static final int[] viewport = new int[4];
    public static final float[] depthRange = { 0f, 1f };

    /** Front then back stencil state: func, ref, value_mask, write_mask, fail, zfail, zpass. */
    public static final int[] stencil = new int[14];

    /** Currently bound shader program — entity/GUI paths bail to the fallback when non-zero. */
    public static int program;

    // Fixed-function lighting: two directional lights' positions/diffuse, summed ambient,
    // light-model ambient and front material emission — the fields writeDraw embeds.
    public static final float[][] lightPosition = new float[2][4];
    public static final float[][] lightDiffuse = new float[2][4];
    public static final float[][] lightAmbient = new float[2][4];
    public static final float[] lightModelAmbient = new float[4];
    public static final float[] emission = new float[4];

    // ----- matrix stack access -----------------------------------------------------

    /** Current top matrix of {@code mode} ({@code GL_MODELVIEW}/{@code GL_PROJECTION}/
     * {@code GL_TEXTURE} — texture applies to {@link #activeUnit}), or null for other modes. */
    private static float[] top(int mode) {
        switch (mode) {
            case GL11.GL_MODELVIEW: return MV[mvDepth];
            case GL11.GL_PROJECTION: return PJ[pjDepth];
            case GL11.GL_TEXTURE: return TEX[activeUnit][texDepth[activeUnit]];
            default: return null;
        }
    }

    public static float[] modelview() {
        return MV[mvDepth];
    }

    public static float[] projection() {
        return PJ[pjDepth];
    }

    public static float[] textureMatrix(int unit) {
        return TEX[unit][texDepth[unit]];
    }

    private static final float[] TMP = new float[16];
    private static final float[] TMP_IN = new float[16];
    /** Generator-matrix scratch ({@code translate}/{@code rotate}/... build it, then multiply). */
    private static final float[] GEN = new float[16];

    /** out = a * b, column-major 4x4 (out[c*4+r] = sum_k a[k*4+r] * b[c*4+k]). */
    private static void multiply(float[] a, float[] b, float[] out) {
        float[] r = TMP;
        for (int c = 0; c < 4; c++) {
            for (int row = 0; row < 4; row++) {
                r[c * 4 + row] = a[row] * b[c * 4]
                        + a[4 + row] * b[c * 4 + 1]
                        + a[8 + row] * b[c * 4 + 2]
                        + a[12 + row] * b[c * 4 + 3];
            }
        }
        System.arraycopy(r, 0, out, 0, 16);
    }

    /** current = current * rhs on the active stack. */
    private static void multTop(float[] rhs) {
        float[] top = top(matrixMode);
        if (top != null) {
            multiply(top, rhs, top);
        }
    }

    /** current = current * rhs where rhs is a pure rotation/linear transform:
     * its fourth column is (0,0,0,1), so output columns 0–2 are three-term
     * products and column 3 is copied through. */
    private static void multTop3x3(float[] rhs) {
        float[] top = top(matrixMode);
        if (top == null) {
            return;
        }
        float[] out = TMP;
        for (int c = 0; c < 3; c++) {
            for (int row = 0; row < 4; row++) {
                out[c * 4 + row] = top[row] * rhs[c * 4]
                        + top[4 + row] * rhs[c * 4 + 1]
                        + top[8 + row] * rhs[c * 4 + 2];
            }
        }
        out[12] = top[12];
        out[13] = top[13];
        out[14] = top[14];
        out[15] = top[15];
        System.arraycopy(out, 0, top, 0, 16);
    }

    private static void identity(float[] m) {
        for (int i = 0; i < 16; i++) {
            m[i] = i % 5 == 0 ? 1f : 0f;
        }
    }

    // ----- state calls fed by GlStream wrappers ------------------------------------

    public static void enable(int cap) {
        version++;
        stateVersion++;
        setEnable(cap, true);
    }

    public static void disable(int cap) {
        version++;
        stateVersion++;
        setEnable(cap, false);
    }

    private static void setEnable(int cap, boolean on) {
        int bit = wireBit(cap);
        if (bit != 0) {
            STATE[0] = on ? STATE[0] | bit : STATE[0] & ~bit;
        }
        switch (cap) {
            case GL11.GL_SCISSOR_TEST -> scissorTest = on;
            case GL11.GL_STENCIL_TEST -> stencilTest = on;
            case GL11.GL_NORMALIZE -> normalize = on;
            case 0x803A -> rescaleNormal = on; // GL_RESCALE_NORMAL
            case GL11.GL_COLOR_MATERIAL -> colorMaterial = on;
            case GL11.GL_COLOR_LOGIC_OP -> {
                logicEnabled = on;
                writeBlend();
            }
            case GL11.GL_TEXTURE_2D -> texture2d[activeUnit] = on;
            default -> {
                if (cap >= GL11.GL_LIGHT0 && cap <= GL11.GL_LIGHT7) {
                    lightEnabled[cap - GL11.GL_LIGHT0] = on;
                }
            }
        }
    }

    /** Whether the mirror already holds {@code cap} as {@code on}: redundant
     * enables/disables then change nothing. False for caps the mirror doesn't track. */
    public static boolean capIs(int cap, boolean on) {
        int bit = wireBit(cap);
        if (bit != 0) {
            return ((STATE[0] & bit) != 0) == on;
        }
        return switch (cap) {
            case GL11.GL_SCISSOR_TEST -> scissorTest == on;
            case GL11.GL_STENCIL_TEST -> stencilTest == on;
            case GL11.GL_NORMALIZE -> normalize == on;
            case 0x803A -> rescaleNormal == on;
            case GL11.GL_COLOR_MATERIAL -> colorMaterial == on;
            case GL11.GL_COLOR_LOGIC_OP -> logicEnabled == on;
            case GL11.GL_TEXTURE_2D -> texture2d[activeUnit] == on;
            default -> cap >= GL11.GL_LIGHT0 && cap <= GL11.GL_LIGHT7 && lightEnabled[cap - GL11.GL_LIGHT0] == on;
        };
    }

    /** Whether depth writes are already {@code write}. */
    public static boolean depthWriteIs(boolean write) {
        return ((STATE[0] & 4) != 0) == write;
    }

    /** Wire-flag bit for a capability, or 0 when the record's flags don't carry it. */
    private static int wireBit(int cap) {
        switch (cap) {
            case GL11.GL_CULL_FACE: return 1;
            case GL11.GL_DEPTH_TEST: return 2;
            case GL11.GL_BLEND: return 8;
            case GL11.GL_LIGHTING: return 16;
            case GL11.GL_ALPHA_TEST: return 32;
            case GL11.GL_FOG: return 1 << 13;
            case GL11.GL_POLYGON_OFFSET_FILL: return 1 << 14;
            case GL11.GL_POLYGON_OFFSET_LINE: return 1 << 15;
            case GL11.GL_POLYGON_OFFSET_POINT: return 1 << 16;
            default: return 0;
        }
    }

    public static void blendFunc(int srcRgb, int dstRgb, int srcA, int dstA) {
        version++;
        stateVersion++;
        BLEND[0] = srcRgb;
        BLEND[1] = dstRgb;
        BLEND[2] = srcA;
        BLEND[3] = dstA;
        writeBlend();
    }

    public static void logicOp(int op) {
        version++;
        stateVersion++;
        logicOp = op;
        writeBlend();
    }

    private static void writeBlend() {
        boolean invert = logicEnabled && logicOp == GL11.GL_OR_REVERSE;
        STATE[2] = invert ? GL11.GL_ONE_MINUS_DST_COLOR : BLEND[0];
        STATE[3] = invert ? GL11.GL_ZERO : BLEND[1];
        STATE[4] = invert ? GL11.GL_ONE_MINUS_DST_COLOR : BLEND[2];
        STATE[5] = invert ? GL11.GL_ZERO : BLEND[3];
    }

    public static void blendEquation(int rgb, int alpha) {
        version++;
        stateVersion++;
        STATE[6] = rgb;
        STATE[7] = alpha;
    }

    public static void depthFunc(int func) {
        version++;
        stateVersion++;
        STATE[1] = func;
    }

    public static void depthMask(boolean write) {
        version++;
        stateVersion++;
        STATE[0] = write ? STATE[0] | 4 : STATE[0] & ~4;
    }

    public static void alphaFunc(int func, float ref) {
        version++;
        stateVersion++;
        STATE[8] = func;
        STATE[9] = Float.floatToRawIntBits(ref);
    }

    public static void cullFace(int mode) {
        version++;
        stateVersion++;
        STATE[0] = (STATE[0] & ~384)
                | (mode == GL11.GL_FRONT ? 128 : mode == GL11.GL_FRONT_AND_BACK ? 256 : 0);
    }

    public static void frontFace(int mode) {
        version++;
        stateVersion++;
        STATE[0] = mode == GL11.GL_CW ? STATE[0] | 64 : STATE[0] & ~64;
    }

    public static void colorMask(boolean r, boolean g, boolean b, boolean a) {
        version++;
        stateVersion++;
        boolean[] v = { r, g, b, a };
        for (int i = 0; i < 4; i++) {
            STATE[0] = v[i] ? STATE[0] & ~(1 << (9 + i)) : STATE[0] | (1 << (9 + i));
        }
    }

    public static void polygonOffset(float factor, float units) {
        version++;
        stateVersion++;
        coldVersion++;
        STATE[14] = Float.floatToRawIntBits(factor);
        STATE[15] = Float.floatToRawIntBits(units);
    }

    public static void blendColor(float r, float g, float b, float a) {
        version++;
        stateVersion++;
        coldVersion++;
        STATE[10] = Float.floatToRawIntBits(r);
        STATE[11] = Float.floatToRawIntBits(g);
        STATE[12] = Float.floatToRawIntBits(b);
        STATE[13] = Float.floatToRawIntBits(a);
    }

    // ----- texture -----------------------------------------------------------------

    public static void activeTexture(int unit) {
        version++;
        stateVersion++;
        coldVersion++;
        int index = unit - GL13.GL_TEXTURE0;
        if (index >= 0 && index < UNITS) {
            activeUnit = index;
        }
    }

    public static void bindTexture(int target, int id) {
        version++;
        stateVersion++;
        coldVersion++;
        if (target == GL11.GL_TEXTURE_2D) {
            boundTexture[activeUnit] = id;
        }
    }

    /** Integer texenv pnames {@code resync} seeds per unit; float pnames are seeded separately. */
    private static final int[] TEXENV_PNAMES = {
            GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE_RGB, GL13.GL_COMBINE_ALPHA,
            GL13.GL_SOURCE0_RGB, GL13.GL_SOURCE1_RGB, GL13.GL_SOURCE2_RGB,
            GL13.GL_SOURCE0_ALPHA, GL13.GL_SOURCE1_ALPHA, GL13.GL_SOURCE2_ALPHA,
            GL13.GL_OPERAND0_RGB, GL13.GL_OPERAND1_RGB, GL13.GL_OPERAND2_RGB,
            GL13.GL_OPERAND0_ALPHA, GL13.GL_OPERAND1_ALPHA, GL13.GL_OPERAND2_ALPHA,
    };

    public static void texCoord(int unit, float s, float t, float r, float q) {
        version++;
        stateVersion++;
        coldVersion++;
        if (unit < UNITS) {
            texCoord[unit][0] = s;
            texCoord[unit][1] = t;
            texCoord[unit][2] = r;
            texCoord[unit][3] = q;
        }
    }

    public static void texEnvi(int pname, int value) {
        version++;
        stateVersion++;
        coldVersion++;
        texEnvVersion++;
        texEnvPut(activeUnit, pname, value);
        switch (pname) {
            case GL11.GL_TEXTURE_ENV_MODE -> texEnvMode[activeUnit] = value;
            case GL13.GL_COMBINE_RGB -> texEnvCombineRgb[activeUnit] = value;
            default -> { }
        }
    }

    /** Float-valued texenv pnames (rgb/alpha scale) stored as bits. */
    public static void texEnvf(int pname, float value) {
        version++;
        stateVersion++;
        coldVersion++;
        texEnvVersion++;
        texEnvPut(activeUnit, pname, Float.floatToRawIntBits(value));
    }

    public static void texEnvColor(float r, float g, float b, float a) {
        version++;
        stateVersion++;
        coldVersion++;
        texEnvVersion++;
        texEnvColor[activeUnit][0] = r;
        texEnvColor[activeUnit][1] = g;
        texEnvColor[activeUnit][2] = b;
        texEnvColor[activeUnit][3] = a;
    }

    // ----- matrices -----------------------------------------------------------------

    public static void matrixMode(int mode) {
        version++;
        matrixMode = mode;
    }

    public static void loadIdentity() {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        float[] top = top(matrixMode);
        if (top != null) {
            identity(top);
        }
    }

    public static void loadMatrix(FloatBuffer m) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        float[] top = top(matrixMode);
        if (top != null && m.remaining() >= 16) {
            for (int i = 0; i < 16; i++) {
                top[i] = m.get(m.position() + i);
            }
        }
    }

    public static void multMatrix(FloatBuffer m) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        if (m.remaining() >= 16) {
            for (int i = 0; i < 16; i++) {
                TMP_IN[i] = m.get(m.position() + i);
            }
            multTop(TMP_IN);
        }
    }

    public static void pushMatrix() {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        switch (matrixMode) {
            case GL11.GL_MODELVIEW -> {
                if (mvDepth + 1 < MV.length) {
                    System.arraycopy(MV[mvDepth], 0, MV[++mvDepth], 0, 16);
                }
            }
            case GL11.GL_PROJECTION -> {
                if (pjDepth + 1 < PJ.length) {
                    System.arraycopy(PJ[pjDepth], 0, PJ[++pjDepth], 0, 16);
                }
            }
            case GL11.GL_TEXTURE -> {
                int[] d = texDepth;
                int u = activeUnit;
                if (d[u] + 1 < TEX[u].length) {
                    System.arraycopy(TEX[u][d[u]], 0, TEX[u][++d[u]], 0, 16);
                }
            }
            default -> { }
        }
    }

    /** Set when a matrix stack pops at depth 0 — GL clamps, so the surviving
     * top is stale. Consumers that need stack-faithful state (the camera
     * snapshot) treat this as rejection; cleared per camera frame. */
    public static boolean stackUnderflow;

    public static void popMatrix() {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        switch (matrixMode) {
            case GL11.GL_MODELVIEW -> {
                if (mvDepth == 0) {
                    stackUnderflow = true;
                } else {
                    mvDepth--;
                }
            }
            case GL11.GL_PROJECTION -> {
                if (pjDepth == 0) {
                    stackUnderflow = true;
                } else {
                    pjDepth--;
                }
            }
            case GL11.GL_TEXTURE -> {
                int u = activeUnit;
                if (texDepth[u] == 0) {
                    stackUnderflow = true;
                } else {
                    texDepth[u]--;
                }
            }
            default -> { }
        }
    }

    public static void translate(double x, double y, double z) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        float[] top = top(matrixMode);
        if (top == null) {
            return;
        }
        float fx = (float) x, fy = (float) y, fz = (float) z;
        for (int row = 0; row < 4; row++) {
            top[12 + row] = top[row] * fx + top[4 + row] * fy + top[8 + row] * fz
                    + top[12 + row];
        }
    }

    public static void scale(double x, double y, double z) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        float[] top = top(matrixMode);
        if (top == null) {
            return;
        }
        float fx = (float) x, fy = (float) y, fz = (float) z;
        for (int row = 0; row < 4; row++) {
            top[row] *= fx;
            top[4 + row] *= fy;
            top[8 + row] *= fz;
        }
    }

    public static void rotate(double angleDeg, double x, double y, double z) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        float[] top = top(matrixMode);
        if (top == null) {
            return;
        }
        double rad = Math.toRadians(angleDeg);
        float c = (float) Math.cos(rad), s = (float) Math.sin(rad);
        if (y == 0 && z == 0 && (x == 1 || x == -1)) {
            rotateAxisX(top, c, x == 1 ? s : -s);
            return;
        }
        if (x == 0 && z == 0 && (y == 1 || y == -1)) {
            rotateAxisY(top, c, y == 1 ? s : -s);
            return;
        }
        if (x == 0 && y == 0 && (z == 1 || z == -1)) {
            rotateAxisZ(top, c, z == 1 ? s : -s);
            return;
        }
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len == 0) {
            return;
        }
        double nx = x / len, ny = y / len, nz = z / len;
        float t = (float) (1 - c);
        float[] m = GEN;
        m[0] = (float) (nx * nx * t + c);
        m[1] = (float) (ny * nx * t + nz * s);
        m[2] = (float) (nz * nx * t - ny * s);
        m[3] = 0;
        m[4] = (float) (nx * ny * t - nz * s);
        m[5] = (float) (ny * ny * t + c);
        m[6] = (float) (nz * ny * t + nx * s);
        m[7] = 0;
        m[8] = (float) (nx * nz * t + ny * s);
        m[9] = (float) (ny * nz * t - nx * s);
        m[10] = (float) (nz * nz * t + c);
        m[11] = 0;
        m[12] = m[13] = m[14] = 0;
        m[15] = 1f;
        multTop3x3(m);
    }

    private static void rotateAxisX(float[] top, float c, float s) {
        for (int row = 0; row < 4; row++) {
            float y = top[4 + row], z = top[8 + row];
            top[4 + row] = y * c + z * s;
            top[8 + row] = z * c - y * s;
        }
    }

    private static void rotateAxisY(float[] top, float c, float s) {
        for (int row = 0; row < 4; row++) {
            float x = top[row], z = top[8 + row];
            top[row] = x * c - z * s;
            top[8 + row] = x * s + z * c;
        }
    }

    private static void rotateAxisZ(float[] top, float c, float s) {
        for (int row = 0; row < 4; row++) {
            float x = top[row], y = top[4 + row];
            top[row] = x * c + y * s;
            top[4 + row] = y * c - x * s;
        }
    }

    public static void ortho(double l, double r, double b, double t, double n, double f) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        float[] top = top(matrixMode);
        if (top == null) {
            return;
        }
        float sx = (float) (2 / (r - l));
        float sy = (float) (2 / (t - b));
        float sz = (float) (-2 / (f - n));
        float tx = (float) (-(r + l) / (r - l));
        float ty = (float) (-(t + b) / (t - b));
        float tz = (float) (-(f + n) / (f - n));
        for (int row = 0; row < 4; row++) {
            float a0 = top[row], a4 = top[4 + row], a8 = top[8 + row];
            top[row] = a0 * sx;
            top[4 + row] = a4 * sy;
            top[8 + row] = a8 * sz;
            top[12 + row] = a0 * tx + a4 * ty + a8 * tz + top[12 + row];
        }
    }

    public static void frustum(double l, double r, double b, double t, double n, double f) {
        version++;
        if (matrixMode != GL11.GL_MODELVIEW) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        identity(GEN);
        GEN[0] = (float) (2 * n / (r - l));
        GEN[5] = (float) (2 * n / (t - b));
        GEN[8] = (float) ((r + l) / (r - l));
        GEN[9] = (float) ((t + b) / (t - b));
        GEN[10] = (float) (-(f + n) / (f - n));
        GEN[11] = -1f;
        GEN[14] = (float) (-2 * f * n / (f - n));
        GEN[15] = 0f;
        multTop(GEN);
    }

    /** {@code Project.gluPerspective}'s internal glFrustum — the call LWJGL makes where the
     * transformer cannot follow, so the wrapper computes the same values here. */
    public static void gluPerspective(float fovy, float aspect, float zNear, float zFar) {
        version++;
        stateVersion++;
        coldVersion++;
        double ymax = zNear * Math.tan(Math.toRadians(fovy) / 2);
        double xmax = ymax * aspect;
        frustum(-xmax, xmax, -ymax, ymax, zNear, zFar);
    }

    // ----- scissor / viewport / depth range / stencil --------------------------------

    public static void scissor(int x, int y, int w, int h) {
        version++;
        stateVersion++;
        coldVersion++;
        scissorBox[0] = x;
        scissorBox[1] = y;
        scissorBox[2] = w;
        scissorBox[3] = h;
    }

    public static void viewport(int x, int y, int w, int h) {
        version++;
        stateVersion++;
        coldVersion++;
        viewport[0] = x;
        viewport[1] = y;
        viewport[2] = w;
        viewport[3] = h;
    }

    public static void depthRange(double near, double far) {
        version++;
        stateVersion++;
        coldVersion++;
        depthRange[0] = (float) near;
        depthRange[1] = (float) far;
    }

    public static void shadeModel(int mode) {
        version++;
        stateVersion++;
        coldVersion++;
        shadeModel = mode;
    }

    public static void stencilFunc(int func, int ref, int mask) {
        version++;
        stateVersion++;
        coldVersion++;
        // The unsuffixed form sets both faces.
        stencil[0] = stencil[7] = func;
        stencil[1] = stencil[8] = ref;
        stencil[2] = stencil[9] = mask;
    }

    public static void stencilOp(int fail, int zfail, int zpass) {
        version++;
        stateVersion++;
        coldVersion++;
        stencil[4] = stencil[11] = fail;
        stencil[5] = stencil[12] = zfail;
        stencil[6] = stencil[13] = zpass;
    }

    public static void stencilMask(int mask) {
        version++;
        stateVersion++;
        coldVersion++;
        stencil[3] = stencil[10] = mask;
    }

    /** face → stencil[] offset: 0 front, 7 back, -1 = both for GL_FRONT_AND_BACK. */
    private static void stencilFace(int face, int i0, int v0, int i1, int v1, int i2, int v2) {
        if (face == GL11.GL_FRONT_AND_BACK) {
            stencil[i0] = stencil[i0 + 7] = v0;
            stencil[i1] = stencil[i1 + 7] = v1;
            stencil[i2] = stencil[i2 + 7] = v2;
        } else {
            int at = face == GL20.GL_BACK ? 7 : 0;
            stencil[at + i0] = v0;
            stencil[at + i1] = v1;
            stencil[at + i2] = v2;
        }
    }

    public static void stencilFuncSeparate(int face, int func, int ref, int mask) {
        version++;
        stateVersion++;
        coldVersion++;
        stencilFace(face, 0, func, 1, ref, 2, mask);
    }

    public static void stencilOpSeparate(int face, int fail, int zfail, int zpass) {
        version++;
        stateVersion++;
        coldVersion++;
        stencilFace(face, 4, fail, 5, zfail, 6, zpass);
    }

    public static void stencilMaskSeparate(int face, int mask) {
        version++;
        stateVersion++;
        coldVersion++;
        stencilFace(face, 3, mask, 3, mask, 3, mask);
    }

    // ----- lights --------------------------------------------------------------------

    public static void light(int light, int pname, FloatBuffer v) {
        version++;
        stateVersion++;
        coldVersion++;
        int index = light - GL11.GL_LIGHT0;
        if (index < 0 || index > 1) {
            return;
        }
        if (pname == GL11.GL_POSITION) {
            // GL stores light positions in eye space: the value is transformed by the
            // modelview at call time. Vanilla enables item lighting under the GUI's
            // flipped/scaled matrix, so the raw direction must not be stored as-is.
            float[] m = MV[mvDepth];
            float x = v.get(v.position());
            float y = v.remaining() >= 2 ? v.get(v.position() + 1) : 0f;
            float z = v.remaining() >= 3 ? v.get(v.position() + 2) : 0f;
            float w = v.remaining() >= 4 ? v.get(v.position() + 3) : 1f;
            lightPosition[index][0] = m[0] * x + m[4] * y + m[8] * z + m[12] * w;
            lightPosition[index][1] = m[1] * x + m[5] * y + m[9] * z + m[13] * w;
            lightPosition[index][2] = m[2] * x + m[6] * y + m[10] * z + m[14] * w;
            lightPosition[index][3] = m[3] * x + m[7] * y + m[11] * z + m[15] * w;
            return;
        }
        float[][] dst = switch (pname) {
            case GL11.GL_DIFFUSE -> lightDiffuse;
            case GL11.GL_AMBIENT -> lightAmbient;
            default -> null;
        };
        if (dst != null) {
            for (int i = 0; i < 4 && i < v.remaining(); i++) {
                dst[index][i] = v.get(v.position() + i);
            }
        }
    }

    public static void lightModel(int pname, FloatBuffer v) {
        version++;
        stateVersion++;
        coldVersion++;
        if (pname == GL11.GL_LIGHT_MODEL_AMBIENT) {
            for (int i = 0; i < 4 && i < v.remaining(); i++) {
                lightModelAmbient[i] = v.get(v.position() + i);
            }
        }
    }

    public static void material(int pname, FloatBuffer v) {
        version++;
        stateVersion++;
        coldVersion++;
        if (pname == GL11.GL_EMISSION) {
            for (int i = 0; i < 4 && i < v.remaining(); i++) {
                emission[i] = v.get(v.position() + i);
            }
        }
    }

    // ----- attrib save/restore ---------------------------------------------------

    /** {@code glPushAttrib}'s mirror side: snapshots the tracked fields the mask
     * covers; {@link #popAttrib} restores those groups. The {@code MOP_RESYNC}
     * these calls used to trigger cannot run once suppression elides driver
     * calls ({@link GlStream#driverStale()}), which left every popped group
     * permanently un-restored — the mirror is the logical truth, so it saves
     * and restores itself. Groups the mirror doesn't track (point/line/pixel/
     * hint/eval/list/accum/stipple) carry nothing either way. */
    private static final int[][] ATTRIB_SNAP = new int[16][];
    private static final int[] ATTRIB_MASK = new int[16];
    private static int attribDepth;

    /** STATE[0] bits each group owns — a pop restores its bits without
     * clobbering fields that share the word with other groups. */
    private static final int POLYGON_FLAGS = 1 | 64 | 128 | 256 | (1 << 14) | (1 << 15) | (1 << 16);
    private static final int DEPTH_FLAGS = 2 | 4;
    private static final int ENABLE_FLAGS = 1 | 2 | 8 | 16 | 32
            | (1 << 13) | (1 << 14) | (1 << 15) | (1 << 16);
    private static final int COLOR_FLAGS = 8 | 32 | (15 << 9);

    private static int packLights() {
        int v = 0;
        for (int i = 0; i < 8; i++) {
            v |= lightEnabled[i] ? 1 << i : 0;
        }
        return v;
    }

    private static void unpackLights(int v) {
        for (int i = 0; i < 8; i++) {
            lightEnabled[i] = (v & 1 << i) != 0;
        }
    }

    private static int packEnables() {
        return (scissorTest ? 1 : 0) | (stencilTest ? 2 : 0) | (normalize ? 4 : 0)
                | (rescaleNormal ? 8 : 0) | (colorMaterial ? 16 : 0) | (logicEnabled ? 32 : 0);
    }

    public static void pushAttrib(int mask) {
        version++;
        stateVersion++;
        coldVersion++;
        if (attribDepth >= ATTRIB_SNAP.length) {
            return;
        }
        // Groups serialize in ascending mask-bit order; restore walks the same order.
        int extra = 0;
        if ((mask & GL11.GL_TEXTURE_BIT) != 0) {
            for (int u = 0; u < UNITS; u++) {
                extra += texEnvParams[u].size();
            }
        }
        int[] snap = new int[400 + 2 * extra];
        int at = 0;
        if ((mask & GL11.GL_CURRENT_BIT) != 0) {
            for (int u = 0; u < UNITS; u++) {
                for (int i = 0; i < 4; i++) {
                    snap[at++] = Float.floatToRawIntBits(texCoord[u][i]);
                }
            }
        }
        if ((mask & GL11.GL_POLYGON_BIT) != 0) {
            snap[at++] = STATE[0];
            snap[at++] = STATE[14];
            snap[at++] = STATE[15];
        }
        if ((mask & GL11.GL_LIGHTING_BIT) != 0) {
            snap[at++] = STATE[0];
            snap[at++] = shadeModel;
            snap[at++] = colorMaterial ? 1 : 0;
            snap[at++] = packLights();
            for (int l = 0; l < 2; l++) {
                for (int i = 0; i < 4; i++) {
                    snap[at++] = Float.floatToRawIntBits(lightAmbient[l][i]);
                }
                for (int i = 0; i < 4; i++) {
                    snap[at++] = Float.floatToRawIntBits(lightDiffuse[l][i]);
                }
                for (int i = 0; i < 4; i++) {
                    snap[at++] = Float.floatToRawIntBits(lightPosition[l][i]);
                }
            }
            for (int i = 0; i < 4; i++) {
                snap[at++] = Float.floatToRawIntBits(lightModelAmbient[i]);
            }
            for (int i = 0; i < 4; i++) {
                snap[at++] = Float.floatToRawIntBits(emission[i]);
            }
        }
        if ((mask & GL11.GL_FOG_BIT) != 0) {
            snap[at++] = STATE[0];
        }
        if ((mask & GL11.GL_DEPTH_BUFFER_BIT) != 0) {
            snap[at++] = STATE[0];
            snap[at++] = STATE[1];
            snap[at++] = Float.floatToRawIntBits(depthRange[0]);
            snap[at++] = Float.floatToRawIntBits(depthRange[1]);
        }
        if ((mask & GL11.GL_STENCIL_BUFFER_BIT) != 0) {
            snap[at++] = stencilTest ? 1 : 0;
            for (int i = 0; i < 14; i++) {
                snap[at++] = stencil[i];
            }
        }
        if ((mask & GL11.GL_VIEWPORT_BIT) != 0) {
            for (int i = 0; i < 4; i++) {
                snap[at++] = viewport[i];
            }
            snap[at++] = Float.floatToRawIntBits(depthRange[0]);
            snap[at++] = Float.floatToRawIntBits(depthRange[1]);
        }
        if ((mask & GL11.GL_TRANSFORM_BIT) != 0) {
            snap[at++] = matrixMode;
        }
        if ((mask & GL11.GL_ENABLE_BIT) != 0) {
            snap[at++] = STATE[0];
            snap[at++] = packEnables();
            snap[at++] = packLights();
            for (int u = 0; u < UNITS; u++) {
                snap[at++] = texture2d[u] ? 1 : 0;
            }
        }
        if ((mask & GL11.GL_COLOR_BUFFER_BIT) != 0) {
            snap[at++] = STATE[0];
            for (int i = 6; i < 14; i++) {
                snap[at++] = STATE[i];
            }
            for (int i = 0; i < 4; i++) {
                snap[at++] = BLEND[i];
            }
            snap[at++] = logicOp;
            snap[at++] = logicEnabled ? 1 : 0;
        }
        if ((mask & GL11.GL_TEXTURE_BIT) != 0) {
            snap[at++] = activeUnit;
            for (int u = 0; u < UNITS; u++) {
                snap[at++] = texture2d[u] ? 1 : 0;
                snap[at++] = boundTexture[u];
                snap[at++] = texEnvDenseMask[u];
                for (int i = 0; i < 27; i++) {
                    snap[at++] = texEnvDense[u][i];
                }
                for (int i = 0; i < 4; i++) {
                    snap[at++] = Float.floatToRawIntBits(texEnvColor[u][i]);
                }
                snap[at++] = texEnvParams[u].size();
                for (java.util.Map.Entry<Integer, Integer> e : texEnvParams[u].entrySet()) {
                    snap[at++] = e.getKey();
                    snap[at++] = e.getValue();
                }
                // Spec restores only the top of each texture matrix stack.
                for (int i = 0; i < 16; i++) {
                    snap[at++] = Float.floatToRawIntBits(TEX[u][texDepth[u]][i]);
                }
            }
        }
        if ((mask & GL11.GL_SCISSOR_BIT) != 0) {
            snap[at++] = scissorTest ? 1 : 0;
            for (int i = 0; i < 4; i++) {
                snap[at++] = scissorBox[i];
            }
        }
        ATTRIB_MASK[attribDepth] = mask;
        ATTRIB_SNAP[attribDepth++] = snap;
    }

    public static void popAttrib() {
        version++;
        stateVersion++;
        coldVersion++;
        if (attribDepth <= 0) {
            return;
        }
        int mask = ATTRIB_MASK[--attribDepth];
        int[] snap = ATTRIB_SNAP[attribDepth];
        ATTRIB_SNAP[attribDepth] = null;
        if (snap == null) {
            return;
        }
        int at = 0;
        if ((mask & GL11.GL_CURRENT_BIT) != 0) {
            for (int u = 0; u < UNITS; u++) {
                for (int i = 0; i < 4; i++) {
                    texCoord[u][i] = Float.intBitsToFloat(snap[at++]);
                }
            }
        }
        if ((mask & GL11.GL_POLYGON_BIT) != 0) {
            STATE[0] = STATE[0] & ~POLYGON_FLAGS | snap[at++] & POLYGON_FLAGS;
            STATE[14] = snap[at++];
            STATE[15] = snap[at++];
        }
        if ((mask & GL11.GL_LIGHTING_BIT) != 0) {
            STATE[0] = STATE[0] & ~16 | snap[at++] & 16;
            shadeModel = snap[at++];
            colorMaterial = snap[at++] != 0;
            unpackLights(snap[at++]);
            for (int l = 0; l < 2; l++) {
                for (int i = 0; i < 4; i++) {
                    lightAmbient[l][i] = Float.intBitsToFloat(snap[at++]);
                }
                for (int i = 0; i < 4; i++) {
                    lightDiffuse[l][i] = Float.intBitsToFloat(snap[at++]);
                }
                for (int i = 0; i < 4; i++) {
                    lightPosition[l][i] = Float.intBitsToFloat(snap[at++]);
                }
            }
            for (int i = 0; i < 4; i++) {
                lightModelAmbient[i] = Float.intBitsToFloat(snap[at++]);
            }
            for (int i = 0; i < 4; i++) {
                emission[i] = Float.intBitsToFloat(snap[at++]);
            }
        }
        if ((mask & GL11.GL_FOG_BIT) != 0) {
            STATE[0] = STATE[0] & ~(1 << 13) | snap[at++] & (1 << 13);
        }
        if ((mask & GL11.GL_DEPTH_BUFFER_BIT) != 0) {
            STATE[0] = STATE[0] & ~DEPTH_FLAGS | snap[at++] & DEPTH_FLAGS;
            STATE[1] = snap[at++];
            depthRange[0] = Float.intBitsToFloat(snap[at++]);
            depthRange[1] = Float.intBitsToFloat(snap[at++]);
        }
        if ((mask & GL11.GL_STENCIL_BUFFER_BIT) != 0) {
            stencilTest = snap[at++] != 0;
            for (int i = 0; i < 14; i++) {
                stencil[i] = snap[at++];
            }
        }
        if ((mask & GL11.GL_VIEWPORT_BIT) != 0) {
            for (int i = 0; i < 4; i++) {
                viewport[i] = snap[at++];
            }
            depthRange[0] = Float.intBitsToFloat(snap[at++]);
            depthRange[1] = Float.intBitsToFloat(snap[at++]);
        }
        if ((mask & GL11.GL_TRANSFORM_BIT) != 0) {
            matrixMode = snap[at++];
        }
        if ((mask & GL11.GL_ENABLE_BIT) != 0) {
            STATE[0] = STATE[0] & ~ENABLE_FLAGS | snap[at++] & ENABLE_FLAGS;
            int en = snap[at++];
            scissorTest = (en & 1) != 0;
            stencilTest = (en & 2) != 0;
            normalize = (en & 4) != 0;
            rescaleNormal = (en & 8) != 0;
            colorMaterial = (en & 16) != 0;
            logicEnabled = (en & 32) != 0;
            unpackLights(snap[at++]);
            for (int u = 0; u < UNITS; u++) {
                texture2d[u] = snap[at++] != 0;
            }
            writeBlend(); // logicEnabled feeds the override blend factors
        }
        if ((mask & GL11.GL_COLOR_BUFFER_BIT) != 0) {
            STATE[0] = STATE[0] & ~COLOR_FLAGS | snap[at++] & COLOR_FLAGS;
            for (int i = 6; i < 14; i++) {
                STATE[i] = snap[at++];
            }
            for (int i = 0; i < 4; i++) {
                BLEND[i] = snap[at++];
            }
            logicOp = snap[at++];
            logicEnabled = snap[at++] != 0;
            writeBlend();
        }
        if ((mask & GL11.GL_TEXTURE_BIT) != 0) {
            activeUnit = snap[at++];
            for (int u = 0; u < UNITS; u++) {
                texture2d[u] = snap[at++] != 0;
                boundTexture[u] = snap[at++];
                texEnvDenseMask[u] = snap[at++];
                for (int i = 0; i < 27; i++) {
                    texEnvDense[u][i] = snap[at++];
                }
                for (int i = 0; i < 4; i++) {
                    texEnvColor[u][i] = Float.intBitsToFloat(snap[at++]);
                }
                texEnvParams[u].clear();
                int n = snap[at++];
                for (int i = 0; i < n; i++) {
                    texEnvParams[u].put(snap[at++], snap[at++]);
                }
                for (int i = 0; i < 16; i++) {
                    TEX[u][texDepth[u]][i] = Float.intBitsToFloat(snap[at++]);
                }
                texEnvMode[u] = texEnvInt(u, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
                texEnvCombineRgb[u] = texEnvInt(u, GL13.GL_COMBINE_RGB, GL13.GL_MODULATE);
            }
            textureMatrixVersion++;
            texEnvVersion++;
        }
        if ((mask & GL11.GL_SCISSOR_BIT) != 0) {
            scissorTest = snap[at++] != 0;
            for (int i = 0; i < 4; i++) {
                scissorBox[i] = snap[at++];
            }
        }
    }

    // ----- op dispatch (GlStream emit + display-list replay) ---------------------------

    private static float f(int bits) {
        return Float.intBitsToFloat(bits);
    }

    /** Applies one recorded op; args sit at {@code buf[at..at+argc)}. Op codes match
     * {@code GlStream}'s OP_/MOP_ constants. */
    public static void applyOp(int op, int[] buf, int at) {
        version++;
        // Matrix-stack ops (and gluPerspective) leave transform-free state alone; only
        // projection/texture matrix changes count for matrixVersion.
        if (!(op >= GlStream.MOP_MATRIX_MODE && op <= GlStream.MOP_FRUSTUM) && op != GlStream.MOP_GLU_PERSPECTIVE) {
            stateVersion++;
            // Beyond the hot ops (compared by value, see hotSnapshot): conservatively cold.
            if (op > GlStream.OP_LOGIC_OP) {
                coldVersion++;
            }
        } else if (matrixMode != GL11.GL_MODELVIEW || op == GlStream.MOP_GLU_PERSPECTIVE) {
            matrixVersion++;
            if (matrixMode == GL11.GL_TEXTURE) {
                textureMatrixVersion++;
            }
        }
        switch (op) {
            case GlStream.OP_ENABLE -> enable(buf[at]);
            case GlStream.OP_DISABLE -> disable(buf[at]);
            case GlStream.OP_BLEND_FUNC -> blendFunc(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case GlStream.OP_BLEND_EQUATION -> blendEquation(buf[at], buf[at + 1]);
            case GlStream.OP_DEPTH_FUNC -> depthFunc(buf[at]);
            case GlStream.OP_DEPTH_MASK -> depthMask(buf[at] != 0);
            case GlStream.OP_ALPHA_FUNC -> alphaFunc(buf[at], f(buf[at + 1]));
            case GlStream.OP_CULL_FACE -> cullFace(buf[at]);
            case GlStream.OP_FRONT_FACE -> frontFace(buf[at]);
            case GlStream.OP_COLOR_MASK -> colorMask(buf[at] != 0, buf[at + 1] != 0, buf[at + 2] != 0, buf[at + 3] != 0);
            case GlStream.OP_POLYGON_OFFSET -> {
                STATE[14] = buf[at];
                STATE[15] = buf[at + 1];
            }
            case GlStream.OP_LOGIC_OP -> logicOp(buf[at]);
            case GlStream.OP_BLEND_COLOR -> {
                for (int i = 0; i < 4; i++) {
                    STATE[10 + i] = buf[at + i];
                }
            }
            case GlStream.MOP_MATRIX_MODE -> matrixMode(buf[at]);
            case GlStream.MOP_PUSH_MATRIX -> pushMatrix();
            case GlStream.MOP_POP_MATRIX -> popMatrix();
            case GlStream.MOP_LOAD_IDENTITY -> loadIdentity();
            case GlStream.MOP_LOAD_MATRIX, GlStream.MOP_MULT_MATRIX -> {
                float[] top = top(matrixMode);
                if (top != null) {
                    float[] m = TMP_IN;
                    for (int i = 0; i < 16; i++) {
                        m[i] = f(buf[at + i]);
                    }
                    if (op == GlStream.MOP_LOAD_MATRIX) {
                        System.arraycopy(m, 0, top, 0, 16);
                    } else {
                        multiply(top, m, top);
                    }
                }
            }
            case GlStream.MOP_TRANSLATE -> translate(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]));
            case GlStream.MOP_ROTATE -> rotate(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case GlStream.MOP_SCALE -> scale(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]));
            case GlStream.MOP_ORTHO -> ortho(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]), f(buf[at + 4]), f(buf[at + 5]));
            case GlStream.MOP_FRUSTUM -> frustum(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]), f(buf[at + 4]), f(buf[at + 5]));
            case GlStream.MOP_GLU_PERSPECTIVE -> gluPerspective(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case GlStream.MOP_ACTIVE_TEXTURE -> activeTexture(buf[at]);
            case GlStream.MOP_BIND_TEXTURE -> bindTexture(buf[at], buf[at + 1]);
            case GlStream.MOP_SHADE_MODEL -> shadeModel(buf[at]);
            case GlStream.MOP_SCISSOR -> scissor(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case GlStream.MOP_VIEWPORT -> viewport(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case GlStream.MOP_DEPTH_RANGE -> depthRange(f(buf[at]), f(buf[at + 1]));
            case GlStream.MOP_STENCIL_FUNC -> stencilFunc(buf[at], buf[at + 1], buf[at + 2]);
            case GlStream.MOP_STENCIL_OP -> stencilOp(buf[at], buf[at + 1], buf[at + 2]);
            case GlStream.MOP_STENCIL_MASK -> stencilMask(buf[at]);
            case GlStream.MOP_STENCIL_FUNC_SEP -> stencilFuncSeparate(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case GlStream.MOP_STENCIL_OP_SEP -> stencilOpSeparate(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case GlStream.MOP_STENCIL_MASK_SEP -> stencilMaskSeparate(buf[at], buf[at + 1]);
            case GlStream.MOP_TEXENV_I -> {
                if (buf[at] == GL11.GL_TEXTURE_ENV) {
                    int pname = buf[at + 1];
                    if (pname == GL13.GL_RGB_SCALE || pname == GL13.GL_ALPHA_SCALE) {
                        texEnvf(pname, f(buf[at + 2]));
                    } else {
                        texEnvi(pname, buf[at + 2]);
                    }
                }
            }
            case GlStream.MOP_TEXENV_FV -> {
                if (buf[at] == GL11.GL_TEXTURE_ENV && buf[at + 1] == GL11.GL_TEXTURE_ENV_COLOR) {
                    texEnvColor(f(buf[at + 2]), f(buf[at + 3]), f(buf[at + 4]), f(buf[at + 5]));
                }
            }
            case GlStream.MOP_LIGHT -> light(buf[at], buf[at + 1], bits4(buf, at + 2));
            case GlStream.MOP_LIGHT_MODEL -> lightModel(buf[at + 1], bits4(buf, at + 2));
            case GlStream.MOP_MATERIAL -> material(buf[at + 1], bits4(buf, at + 2));
            case GlStream.MOP_TEX_COORD -> texCoord(0, f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case GlStream.MOP_MULTI_TEX_COORD -> texCoord(buf[at] - GL13.GL_TEXTURE0, f(buf[at + 1]), f(buf[at + 2]), 0, 1f);
            case GlStream.MOP_USE_PROGRAM -> program = buf[at];
            case GlStream.MOP_RESYNC -> resync();
            case GlStream.MOP_PUSH_ATTRIB -> pushAttrib(buf[at]);
            case GlStream.MOP_POP_ATTRIB -> popAttrib();
            default -> { }
        }
    }

    /** Reads four float-bits args into a scratch buffer for the {@code light}/{@code material}
     * overloads, which take a FloatBuffer. */
    private static FloatBuffer bits4(int[] buf, int at) {
        FLOATS4.clear();
        for (int i = 0; i < 4; i++) {
            FLOATS4.put(i, f(buf[at + i]));
        }
        return FLOATS4;
    }

    private static final FloatBuffer FLOATS4 = BufferUtils.createFloatBuffer(4);

    // ----- queries answered from the mirror --------------------------------------------
    // The mirror is the logical truth — under suppression the driver is deliberately
    // stale, and even with calls forwarded these answers are what the caller's own
    // state writes imply. Every method returns null/false for pnames the mirror
    // doesn't track so the wrapper falls through to the real driver.

    /** {@code glGetInteger} for a tracked pname, or null to fall through. */
    public static Integer queryInteger(int pname) {
        switch (pname) {
            case GL11.GL_CULL_FACE_MODE -> {
                int bits = STATE[0] & 384;
                return bits == 128 ? GL11.GL_FRONT
                        : bits == 256 ? GL11.GL_FRONT_AND_BACK : GL11.GL_BACK;
            }
            case GL11.GL_FRONT_FACE -> {
                return (STATE[0] & 64) != 0 ? GL11.GL_CW : GL11.GL_CCW;
            }
            case GL11.GL_DEPTH_FUNC -> { return STATE[1]; }
            case GL11.GL_DEPTH_WRITEMASK -> { return (STATE[0] & 4) != 0 ? 1 : 0; }
            case GL11.GL_BLEND_SRC -> { return BLEND[0]; }
            case GL11.GL_BLEND_DST -> { return BLEND[1]; }
            case GL14.GL_BLEND_SRC_RGB -> { return BLEND[0]; }
            case GL14.GL_BLEND_DST_RGB -> { return BLEND[1]; }
            case GL14.GL_BLEND_SRC_ALPHA -> { return BLEND[2]; }
            case GL14.GL_BLEND_DST_ALPHA -> { return BLEND[3]; }
            case GL20.GL_BLEND_EQUATION_RGB -> { return STATE[6]; }
            case GL20.GL_BLEND_EQUATION_ALPHA -> { return STATE[7]; }
            case GL11.GL_ALPHA_TEST_FUNC -> { return STATE[8]; }
            case GL11.GL_ALPHA_TEST_REF -> {
                return Math.round(Float.intBitsToFloat(STATE[9]));
            }
            case GL11.GL_POLYGON_OFFSET_FACTOR -> {
                return Math.round(Float.intBitsToFloat(STATE[14]));
            }
            case GL11.GL_POLYGON_OFFSET_UNITS -> {
                return Math.round(Float.intBitsToFloat(STATE[15]));
            }
            case GL11.GL_LOGIC_OP_MODE -> { return logicOp; }
            case GL11.GL_SHADE_MODEL -> { return shadeModel; }
            case GL11.GL_MATRIX_MODE -> { return matrixMode; }
            case GL13.GL_ACTIVE_TEXTURE -> { return GL13.GL_TEXTURE0 + activeUnit; }
            case GL11.GL_TEXTURE_BINDING_2D -> { return boundTexture[activeUnit]; }
            case GL30.GL_DRAW_FRAMEBUFFER_BINDING -> { return GlObjects.drawFramebuffer; }
            case GL30.GL_READ_FRAMEBUFFER_BINDING -> { return GlObjects.readFramebuffer; }
            case GL15.GL_ARRAY_BUFFER_BINDING -> { return GlObjects.boundArrayBuffer; }
            case GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING -> { return GlObjects.boundElementBuffer; }
            case GL20.GL_CURRENT_PROGRAM -> { return program; }
            case GL11.GL_MODELVIEW_STACK_DEPTH -> { return mvDepth + 1; }
            case GL11.GL_PROJECTION_STACK_DEPTH -> { return pjDepth + 1; }
            case GL11.GL_TEXTURE_STACK_DEPTH -> { return texDepth[activeUnit] + 1; }
            case GL11.GL_ATTRIB_STACK_DEPTH -> { return attribDepth; }
            case GL11.GL_STENCIL_FUNC -> { return stencil[0]; }
            case GL11.GL_STENCIL_REF -> { return stencil[1]; }
            case GL11.GL_STENCIL_VALUE_MASK -> { return stencil[2]; }
            case GL11.GL_STENCIL_WRITEMASK -> { return stencil[3]; }
            case GL11.GL_STENCIL_FAIL -> { return stencil[4]; }
            case GL11.GL_STENCIL_PASS_DEPTH_FAIL -> { return stencil[5]; }
            case GL11.GL_STENCIL_PASS_DEPTH_PASS -> { return stencil[6]; }
            case GL20.GL_STENCIL_BACK_FUNC -> { return stencil[7]; }
            case GL20.GL_STENCIL_BACK_REF -> { return stencil[8]; }
            case GL20.GL_STENCIL_BACK_VALUE_MASK -> { return stencil[9]; }
            case GL20.GL_STENCIL_BACK_WRITEMASK -> { return stencil[10]; }
            case GL20.GL_STENCIL_BACK_FAIL -> { return stencil[11]; }
            case GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL -> { return stencil[12]; }
            case GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS -> { return stencil[13]; }
            default -> {
                // Enable caps are legal glGetInteger pnames too (0/1 answers).
                Boolean en = queryEnabled(pname);
                return en == null ? null : en ? 1 : 0;
            }
        }
    }

    /** {@code glIsEnabled} for a tracked capability, or null to fall through. */
    public static Boolean queryEnabled(int cap) {
        int bit = wireBit(cap);
        if (bit != 0) {
            return (STATE[0] & bit) != 0;
        }
        switch (cap) {
            case GL11.GL_SCISSOR_TEST -> { return scissorTest; }
            case GL11.GL_STENCIL_TEST -> { return stencilTest; }
            case GL11.GL_NORMALIZE -> { return normalize; }
            case 0x803A -> { return rescaleNormal; } // GL_RESCALE_NORMAL
            case GL11.GL_COLOR_MATERIAL -> { return colorMaterial; }
            case GL11.GL_COLOR_LOGIC_OP -> { return logicEnabled; }
            case GL11.GL_TEXTURE_2D -> { return texture2d[activeUnit]; }
            default -> {
                if (cap >= GL11.GL_LIGHT0 && cap <= GL11.GL_LIGHT7) {
                    return lightEnabled[cap - GL11.GL_LIGHT0];
                }
                return null;
            }
        }
    }

    /** {@code glGetFloat(pname)} for a tracked scalar, or null. */
    public static Float queryFloat(int pname) {
        return switch (pname) {
            case GL11.GL_ALPHA_TEST_REF -> Float.intBitsToFloat(STATE[9]);
            case GL11.GL_POLYGON_OFFSET_FACTOR -> Float.intBitsToFloat(STATE[14]);
            case GL11.GL_POLYGON_OFFSET_UNITS -> Float.intBitsToFloat(STATE[15]);
            default -> null;
        };
    }

    /** {@code glGetFloatv(pname, out)} for a tracked pname — writes {@code out}
     * and returns true, or returns false to fall through. */
    public static boolean queryFloatv(int pname, FloatBuffer out) {
        float[] src;
        int n;
        switch (pname) {
            case GL11.GL_MODELVIEW_MATRIX -> { src = MV[mvDepth]; n = 16; }
            case GL11.GL_PROJECTION_MATRIX -> { src = PJ[pjDepth]; n = 16; }
            case GL11.GL_TEXTURE_MATRIX -> {
                src = TEX[activeUnit][texDepth[activeUnit]];
                n = 16;
            }
            case GL11.GL_CURRENT_TEXTURE_COORDS -> { src = texCoord[activeUnit]; n = 4; }
            case GL11.GL_LIGHT_MODEL_AMBIENT -> { src = lightModelAmbient; n = 4; }
            case GL11.GL_DEPTH_RANGE -> { src = depthRange; n = 2; }
            case GL14.GL_BLEND_COLOR -> {
                if (out.remaining() < 4) {
                    return false;
                }
                for (int i = 0; i < 4; i++) {
                    out.put(out.position() + i, Float.intBitsToFloat(STATE[10 + i]));
                }
                return true;
            }
            default -> { return false; }
        }
        if (out.remaining() < n) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            out.put(out.position() + i, src[i]);
        }
        return true;
    }

    /** {@code glGetIntegerv(pname, out)} — vector pnames tracked here, scalars
     * delegated to {@link #queryInteger}. */
    public static boolean queryIntegerv(int pname, IntBuffer out) {
        int[] src = switch (pname) {
            case GL11.GL_VIEWPORT -> viewport;
            case GL11.GL_SCISSOR_BOX -> scissorBox;
            default -> null;
        };
        if (src != null) {
            if (out.remaining() < 4) {
                return false;
            }
            for (int i = 0; i < 4; i++) {
                out.put(out.position() + i, src[i]);
            }
            return true;
        }
        Integer v = queryInteger(pname);
        if (v != null && out.remaining() >= 1) {
            out.put(out.position(), v);
            return true;
        }
        return false;
    }

    /** {@code glGetDoublev(pname, out)} for a tracked pname. */
    public static boolean queryDoublev(int pname, DoubleBuffer out) {
        if (pname == GL11.GL_DEPTH_RANGE && out.remaining() >= 2) {
            out.put(out.position(), depthRange[0]);
            out.put(out.position() + 1, depthRange[1]);
            return true;
        }
        return false;
    }

    /** {@code glGetBoolean(pname)} for a tracked scalar, or null. */
    public static Boolean queryBoolean(int pname) {
        if (pname == GL11.GL_DEPTH_WRITEMASK) {
            return (STATE[0] & 4) != 0;
        }
        return queryEnabled(pname);
    }

    /** {@code glGetBooleanv(pname, out)} — color mask as bytes, or enable caps
     * delegated to {@link #queryEnabled}. */
    public static boolean queryBooleanv(int pname, ByteBuffer out) {
        if (pname == GL11.GL_COLOR_WRITEMASK) {
            if (out.remaining() < 4) {
                return false;
            }
            for (int i = 0; i < 4; i++) {
                out.put(out.position() + i, (byte) ((STATE[0] & 1 << (9 + i)) == 0 ? 1 : 0));
            }
            return true;
        }
        Boolean en = queryEnabled(pname);
        if (en != null && out.remaining() >= 1) {
            out.put(out.position(), (byte) (en ? 1 : 0));
            return true;
        }
        return false;
    }

    /** Spec defaults for the tracked texenv pnames — the mirror holds whatever
     * the caller last set, so an unset pname can only differ from these if a
     * raw call bypassed the stream (which resync already catches). Null = the
     * pname isn't texenv state we can answer. */
    private static Integer texEnvDefault(int pname) {
        return switch (pname) {
            case GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE_RGB, GL13.GL_COMBINE_ALPHA ->
                    GL11.GL_MODULATE;
            case GL13.GL_RGB_SCALE, GL13.GL_ALPHA_SCALE -> Float.floatToRawIntBits(1f);
            case GL13.GL_SOURCE0_RGB, GL13.GL_SOURCE0_ALPHA -> GL13.GL_TEXTURE;
            case GL13.GL_SOURCE1_RGB, GL13.GL_SOURCE1_ALPHA -> GL13.GL_PREVIOUS;
            case GL13.GL_SOURCE2_RGB, GL13.GL_SOURCE2_ALPHA -> GL13.GL_CONSTANT;
            case GL13.GL_OPERAND0_RGB, GL13.GL_OPERAND1_RGB -> GL11.GL_SRC_COLOR;
            case GL13.GL_OPERAND2_RGB, GL13.GL_OPERAND0_ALPHA,
                    GL13.GL_OPERAND1_ALPHA, GL13.GL_OPERAND2_ALPHA -> GL11.GL_SRC_ALPHA;
            default -> null;
        };
    }

    /** {@code glGetTexEnvi} for {@code GL_TEXTURE_ENV}. Scale pnames are stored
     * as float bits — the int query truncates them like the driver does. */
    public static Integer queryTexEnvi(int target, int pname) {
        if (target != GL11.GL_TEXTURE_ENV) {
            return null;
        }
        Integer def = texEnvDefault(pname);
        if (def == null) {
            return null;
        }
        int v = texEnvInt(activeUnit, pname, def);
        if (pname == GL13.GL_RGB_SCALE || pname == GL13.GL_ALPHA_SCALE) {
            return Math.round(Float.intBitsToFloat(v));
        }
        return v;
    }

    /** {@code glGetTexEnvf} for {@code GL_TEXTURE_ENV}. */
    public static Float queryTexEnvf(int target, int pname) {
        if (target != GL11.GL_TEXTURE_ENV) {
            return null;
        }
        Integer def = texEnvDefault(pname);
        if (def == null) {
            return null;
        }
        int v = texEnvInt(activeUnit, pname, def);
        if (pname == GL13.GL_RGB_SCALE || pname == GL13.GL_ALPHA_SCALE) {
            return Float.intBitsToFloat(v);
        }
        return (float) v;
    }

    /** {@code glGetTexEnvfv} — the color comes from its tracked field; other
     * pnames delegate to {@link #queryTexEnvf}. */
    public static boolean queryTexEnvfv(int target, int pname, FloatBuffer out) {
        if (target != GL11.GL_TEXTURE_ENV) {
            return false;
        }
        if (pname == GL11.GL_TEXTURE_ENV_COLOR) {
            if (out.remaining() < 4) {
                return false;
            }
            for (int i = 0; i < 4; i++) {
                out.put(out.position() + i, texEnvColor[activeUnit][i]);
            }
            return true;
        }
        Float v = queryTexEnvf(target, pname);
        if (v != null && out.remaining() >= 1) {
            out.put(out.position(), v);
            return true;
        }
        return false;
    }

    /** {@code glGetTexEnviv} — delegates to {@link #queryTexEnvi}. */
    public static boolean queryTexEnviv(int target, int pname, IntBuffer out) {
        Integer v = queryTexEnvi(target, pname);
        if (v != null && out.remaining() >= 1) {
            out.put(out.position(), v);
            return true;
        }
        return false;
    }

    /** {@code glGetLightfv} for lights 0-1 (the only tracked ones). */
    public static boolean queryLightfv(int light, int pname, FloatBuffer out) {
        int index = light - GL11.GL_LIGHT0;
        if (index < 0 || index > 1 || out.remaining() < 4) {
            return false;
        }
        float[] src = switch (pname) {
            case GL11.GL_POSITION -> lightPosition[index];
            case GL11.GL_DIFFUSE -> lightDiffuse[index];
            case GL11.GL_AMBIENT -> lightAmbient[index];
            default -> null;
        };
        if (src == null) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            out.put(out.position() + i, src[i]);
        }
        return true;
    }

    /** {@code glGetMaterialfv} — only front-face GL_EMISSION is tracked. */
    public static boolean queryMaterialfv(int face, int pname, FloatBuffer out) {
        if (face != GL11.GL_FRONT || pname != GL11.GL_EMISSION || out.remaining() < 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            out.put(out.position() + i, emission[i]);
        }
        return true;
    }

    // ----- resync + verify -----------------------------------------------------------

    private static final IntBuffer INTS = BufferUtils.createIntBuffer(16);
    private static final FloatBuffer FLOATS = BufferUtils.createFloatBuffer(16);
    private static final DoubleBuffer DOUBLES = BufferUtils.createDoubleBuffer(4);
    private static final ByteBuffer MASK = BufferUtils.createByteBuffer(16);

    /** Re-reads every mirrored field from the real driver — the per-frame anchor that bounds
     * drift from calls the transformer cannot see. ~60 queries once per render tick.
     * Disabled permanently once suppression elides driver calls ({@link GlStream#driverStale()}):
     * the driver then holds deliberately stale state and pulling it in would corrupt the
     * mirror's logical truth. */
    public static void resync() {
        version++;
        matrixVersion++;
        textureMatrixVersion++;
        texEnvVersion++;
        stateVersion++;
        coldVersion++;
        if (GlStream.driverStale()) {
            return;
        }
        readDriver();
    }

    /** GL-less: seeds the mirror once from the software GL, which still holds GL's
     * initial values; from then on the mirror is the only truth. */
    public static void seed() {
        version++;
        matrixVersion++;
        textureMatrixVersion++;
        texEnvVersion++;
        stateVersion++;
        coldVersion++;
        readDriver();
    }

    private static void readDriver() {
        int[] s = STATE;
        int flags = (GL11.glIsEnabled(GL11.GL_CULL_FACE) ? 1 : 0)
                | (GL11.glIsEnabled(GL11.GL_DEPTH_TEST) ? 2 : 0)
                | (GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK) ? 4 : 0)
                | (GL11.glIsEnabled(GL11.GL_BLEND) ? 8 : 0)
                | (GL11.glIsEnabled(GL11.GL_LIGHTING) ? 16 : 0)
                | (GL11.glIsEnabled(GL11.GL_ALPHA_TEST) ? 32 : 0)
                | (GL11.glGetInteger(GL11.GL_FRONT_FACE) == GL11.GL_CW ? 64 : 0)
                | (GL11.glIsEnabled(GL11.GL_FOG) ? 1 << 13 : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL) ? 1 << 14 : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_LINE) ? 1 << 15 : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_POINT) ? 1 << 16 : 0);
        int cull = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
        flags |= cull == GL11.GL_FRONT ? 128 : cull == GL11.GL_FRONT_AND_BACK ? 256 : 0;
        MASK.clear();
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, MASK);
        for (int i = 0; i < 4; i++) {
            flags |= MASK.get(i) == 0 ? 1 << (9 + i) : 0;
        }
        s[0] = flags;
        s[1] = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        BLEND[0] = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        BLEND[1] = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        BLEND[2] = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        BLEND[3] = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        logicEnabled = GL11.glIsEnabled(GL11.GL_COLOR_LOGIC_OP);
        logicOp = GL11.glGetInteger(GL11.GL_LOGIC_OP_MODE);
        writeBlend();
        s[6] = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB);
        s[7] = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA);
        s[8] = GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC);
        s[9] = Float.floatToRawIntBits(GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        FLOATS.clear();
        GL11.glGetFloatv(GL14.GL_BLEND_COLOR, FLOATS);
        for (int i = 0; i < 4; i++) {
            s[10 + i] = Float.floatToRawIntBits(FLOATS.get(i));
        }
        s[14] = Float.floatToRawIntBits(GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR));
        s[15] = Float.floatToRawIntBits(GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS));

        GlObjects.drawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        GlObjects.readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GlObjects.boundArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        GlObjects.boundElementBuffer = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);

        scissorTest = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        stencilTest = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
        normalize = GL11.glIsEnabled(GL11.GL_NORMALIZE);
        rescaleNormal = GL11.glIsEnabled(0x803A);
        colorMaterial = GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL);
        for (int i = 0; i < 8; i++) {
            lightEnabled[i] = GL11.glIsEnabled(GL11.GL_LIGHT0 + i);
        }
        shadeModel = GL11.glGetInteger(GL11.GL_SHADE_MODEL);

        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE) - GL13.GL_TEXTURE0;
        activeUnit = unit >= 0 && unit < UNITS ? unit : 0;
        int previous = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        for (int u = 0; u < UNITS; u++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
            texture2d[u] = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
            boundTexture[u] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_CURRENT_TEXTURE_COORDS, FLOATS);
            for (int i = 0; i < 4; i++) {
                texCoord[u][i] = FLOATS.get(i);
            }
            texEnvMode[u] = GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
            texEnvCombineRgb[u] = GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB);
            texEnvParams[u].clear();
            texEnvDenseMask[u] = 0;
            for (int pname : TEXENV_PNAMES) {
                texEnvPut(u, pname, GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, pname));
            }
            texEnvPut(u, GL13.GL_RGB_SCALE, Float.floatToRawIntBits(GL11.glGetTexEnvf(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE)));
            texEnvPut(u, GL13.GL_ALPHA_SCALE, Float.floatToRawIntBits(GL11.glGetTexEnvf(GL11.GL_TEXTURE_ENV, GL13.GL_ALPHA_SCALE)));
            FLOATS.clear();
            GL11.glGetTexEnvfv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, FLOATS);
            for (int i = 0; i < 4; i++) {
                texEnvColor[u][i] = FLOATS.get(i);
            }
            texDepth[u] = 0;
            matrixMode = GL11.GL_TEXTURE;
            GL11.glGetFloatv(GL11.GL_TEXTURE_MATRIX, TEX[u][0]);
        }
        GL13.glActiveTexture(previous);

        matrixMode = GL11.GL_MODELVIEW;
        mvDepth = 0;
        GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, MV[0]);
        pjDepth = 0;
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, PJ[0]);
        matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        // The driver holds the real depths while it accepts calls: re-anchor the
        // elision guard's shadow counts here (it self-disables once driverStale).
        GlStream.noteStacks(matrixMode,
                GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH),
                GL11.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH),
                GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH),
                GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH));

        INTS.clear();
        GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, INTS);
        for (int i = 0; i < 4; i++) {
            scissorBox[i] = INTS.get(i);
        }
        INTS.clear();
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, INTS);
        for (int i = 0; i < 4; i++) {
            viewport[i] = INTS.get(i);
        }
        DOUBLES.clear();
        GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, DOUBLES);
        depthRange[0] = (float) DOUBLES.get(0);
        depthRange[1] = (float) DOUBLES.get(1);

        int[] front = { GL11.GL_STENCIL_FUNC, GL11.GL_STENCIL_REF, GL11.GL_STENCIL_VALUE_MASK,
                GL11.GL_STENCIL_WRITEMASK, GL11.GL_STENCIL_FAIL, GL11.GL_STENCIL_PASS_DEPTH_FAIL,
                GL11.GL_STENCIL_PASS_DEPTH_PASS };
        int[] back = { GL20.GL_STENCIL_BACK_FUNC, GL20.GL_STENCIL_BACK_REF, GL20.GL_STENCIL_BACK_VALUE_MASK,
                GL20.GL_STENCIL_BACK_WRITEMASK, GL20.GL_STENCIL_BACK_FAIL,
                GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL, GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS };
        for (int i = 0; i < 7; i++) {
            stencil[i] = GL11.glGetInteger(front[i]);
            stencil[7 + i] = GL11.glGetInteger(back[i]);
        }

        for (int l = 0; l < 2; l++) {
            FLOATS.clear();
            GL11.glGetLightfv(GL11.GL_LIGHT0 + l, GL11.GL_POSITION, FLOATS);
            for (int i = 0; i < 4; i++) {
                lightPosition[l][i] = FLOATS.get(i);
            }
            FLOATS.clear();
            GL11.glGetLightfv(GL11.GL_LIGHT0 + l, GL11.GL_DIFFUSE, FLOATS);
            for (int i = 0; i < 4; i++) {
                lightDiffuse[l][i] = FLOATS.get(i);
            }
            FLOATS.clear();
            GL11.glGetLightfv(GL11.GL_LIGHT0 + l, GL11.GL_AMBIENT, FLOATS);
            for (int i = 0; i < 4; i++) {
                lightAmbient[l][i] = FLOATS.get(i);
            }
        }
        FLOATS.clear();
        GL11.glGetFloatv(GL11.GL_LIGHT_MODEL_AMBIENT, FLOATS);
        for (int i = 0; i < 4; i++) {
            lightModelAmbient[i] = FLOATS.get(i);
        }
        FLOATS.clear();
        GL11.glGetMaterialfv(GL11.GL_FRONT, GL11.GL_EMISSION, FLOATS);
        for (int i = 0; i < 4; i++) {
            emission[i] = FLOATS.get(i);
        }
        program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
    }

    // ----- frame-end verification ------------------------------------------------------

    private static final java.util.Set<String> DRIFT = new java.util.TreeSet<>();
    private static int verifyFailures;
    private static long verifyNextLog;
    private static int verifyFrame;
    private static final int VERIFY_STRIDE = 300;

    /** Compares the mirror against the real driver; mismatches name the field that drifted,
     * which is exactly the call a wrapper is missing. Runs on a stride — a missing hook drifts
     * every frame, so sampling catches it while keeping ~55 driver queries off the hot path. */
    public static void verify() {
        version++;
        stateVersion++;
        if (++verifyFrame % VERIFY_STRIDE != 0) {
            return;
        }
        DRIFT.clear();
        // Once suppression elides driver calls the driver is deliberately stale
        // for every elidable field; only never-elided state (active unit,
        // bindings, viewport) can still be compared meaningfully then.
        boolean stale = GlStream.driverStale();
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        if (active != GL13.GL_TEXTURE0 + activeUnit) {
            DRIFT.add("active_unit");
        }
        for (int u = 0; u < UNITS; u++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
            if (boundTexture[u] != GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)) {
                DRIFT.add("bind" + u);
            }
            if (stale) {
                continue;
            }
            if (texture2d[u] != GL11.glIsEnabled(GL11.GL_TEXTURE_2D)) {
                DRIFT.add("tex2d" + u);
            }
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_TEXTURE_MATRIX, FLOATS);
            if (driftFloats(TEX[u][texDepth[u]], FLOATS)) {
                DRIFT.add("tex_matrix" + u);
            }
            if (texEnvMode[u] != GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE)
                    || texEnvCombineRgb[u] != GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB)) {
                DRIFT.add("texenv" + u);
            }
        }
        GL13.glActiveTexture(active);
        INTS.clear();
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, INTS);
        for (int i = 0; i < 4; i++) {
            if (viewport[i] != INTS.get(i)) {
                DRIFT.add("viewport");
                break;
            }
        }
        if (!stale) {
            if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST) != scissorTest) {
                DRIFT.add("scissor_enable");
            }
            if (GL11.glIsEnabled(GL11.GL_STENCIL_TEST) != stencilTest) {
                DRIFT.add("stencil_enable");
            }
            if (GL11.glIsEnabled(GL11.GL_NORMALIZE) != normalize) {
                DRIFT.add("normalize");
            }
            if (GL11.glIsEnabled(0x803A) != rescaleNormal) {
                DRIFT.add("rescale_normal");
            }
            if (shadeModel != GL11.glGetInteger(GL11.GL_SHADE_MODEL)) {
                DRIFT.add("shade_model");
            }
            if (program != GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM)) {
                DRIFT.add("program");
            }
            if (matrixMode != GL11.glGetInteger(GL11.GL_MATRIX_MODE)) {
                DRIFT.add("matrix_mode");
            }
            DOUBLES.clear();
            GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, DOUBLES);
            if (depthRange[0] != (float) DOUBLES.get(0) || depthRange[1] != (float) DOUBLES.get(1)) {
                DRIFT.add("depth_range");
            }
            if (stencilTest) {
                int[] front = { GL11.GL_STENCIL_FUNC, GL11.GL_STENCIL_REF, GL11.GL_STENCIL_VALUE_MASK,
                        GL11.GL_STENCIL_WRITEMASK, GL11.GL_STENCIL_FAIL,
                        GL11.GL_STENCIL_PASS_DEPTH_FAIL, GL11.GL_STENCIL_PASS_DEPTH_PASS };
                int[] back = { GL20.GL_STENCIL_BACK_FUNC, GL20.GL_STENCIL_BACK_REF,
                        GL20.GL_STENCIL_BACK_VALUE_MASK, GL20.GL_STENCIL_BACK_WRITEMASK,
                        GL20.GL_STENCIL_BACK_FAIL, GL20.GL_STENCIL_BACK_PASS_DEPTH_FAIL,
                        GL20.GL_STENCIL_BACK_PASS_DEPTH_PASS };
                for (int i = 0; i < 7; i++) {
                    if (stencil[i] != GL11.glGetInteger(front[i])
                            || stencil[7 + i] != GL11.glGetInteger(back[i])) {
                        DRIFT.add("stencil" + i);
                    }
                }
            }
            if (STATE[0] != flagsQuery() || STATE[1] != GL11.glGetInteger(GL11.GL_DEPTH_FUNC)
                    || BLEND[0] != GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB)
                    || BLEND[1] != GL11.glGetInteger(GL14.GL_BLEND_DST_RGB)) {
                DRIFT.add("state_block");
            }
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, FLOATS);
            if (driftFloats(MV[mvDepth], FLOATS)) {
                DRIFT.add("modelview");
            }
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, FLOATS);
            if (driftFloats(PJ[pjDepth], FLOATS)) {
                DRIFT.add("projection");
            }
            INTS.clear();
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, INTS);
            for (int i = 0; i < 4; i++) {
                if (scissorBox[i] != INTS.get(i)) {
                    DRIFT.add("scissor_box");
                    break;
                }
            }
            for (int l = 0; l < 2; l++) {
                FLOATS.clear();
                GL11.glGetLightfv(GL11.GL_LIGHT0 + l, GL11.GL_POSITION, FLOATS);
                for (int i = 0; i < 4 && !DRIFT.contains("light_pos" + l); i++) {
                    if (driftf(lightPosition[l][i], FLOATS.get(i))) {
                        DRIFT.add("light_pos" + l);
                    }
                }
                FLOATS.clear();
                GL11.glGetLightfv(GL11.GL_LIGHT0 + l, GL11.GL_DIFFUSE, FLOATS);
                for (int i = 0; i < 4 && !DRIFT.contains("light_diff" + l); i++) {
                    if (driftf(lightDiffuse[l][i], FLOATS.get(i))) {
                        DRIFT.add("light_diff" + l);
                    }
                }
                FLOATS.clear();
                GL11.glGetLightfv(GL11.GL_LIGHT0 + l, GL11.GL_AMBIENT, FLOATS);
                for (int i = 0; i < 4 && !DRIFT.contains("light_amb" + l); i++) {
                    if (driftf(lightAmbient[l][i], FLOATS.get(i))) {
                        DRIFT.add("light_amb" + l);
                    }
                }
            }
            FLOATS.clear();
            GL11.glGetFloatv(GL11.GL_LIGHT_MODEL_AMBIENT, FLOATS);
            for (int i = 0; i < 4; i++) {
                if (driftf(lightModelAmbient[i], FLOATS.get(i))) {
                    DRIFT.add("light_model_ambient");
                    break;
                }
            }
            FLOATS.clear();
            GL11.glGetMaterialfv(GL11.GL_FRONT, GL11.GL_EMISSION, FLOATS);
            for (int i = 0; i < 4; i++) {
                if (driftf(emission[i], FLOATS.get(i))) {
                    DRIFT.add("emission");
                    break;
                }
            }
        }
        if (!DRIFT.isEmpty()) {
            verifyFailures += DRIFT.size();
            long now = System.nanoTime();
            if (now > verifyNextLog) {
                verifyNextLog = now + 5_000_000_000L;
                com.rustvulkan.RustVulkanMod.LOGGER.warn(
                        "gl mirror drift: {} fields {}", verifyFailures, DRIFT);
            }
        }
    }

    /** Mirror float math vs the driver's rounding can differ by a few ULPs; a real
     * missing call diverges far past this. */
    private static boolean driftf(float expected, float actual) {
        return Math.abs(expected - actual) > 1.0e-3f;
    }

    private static boolean driftFloats(float[] expected, FloatBuffer actual) {
        for (int i = 0; i < 16; i++) {
            if (driftf(expected[i], actual.get(i))) {
                return true;
            }
        }
        return false;
    }

    private static int flagsQuery() {
        int flags = (GL11.glIsEnabled(GL11.GL_CULL_FACE) ? 1 : 0)
                | (GL11.glIsEnabled(GL11.GL_DEPTH_TEST) ? 2 : 0)
                | (GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK) ? 4 : 0)
                | (GL11.glIsEnabled(GL11.GL_BLEND) ? 8 : 0)
                | (GL11.glIsEnabled(GL11.GL_LIGHTING) ? 16 : 0)
                | (GL11.glIsEnabled(GL11.GL_ALPHA_TEST) ? 32 : 0)
                | (GL11.glGetInteger(GL11.GL_FRONT_FACE) == GL11.GL_CW ? 64 : 0)
                | (GL11.glIsEnabled(GL11.GL_FOG) ? 1 << 13 : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL) ? 1 << 14 : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_LINE) ? 1 << 15 : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_POINT) ? 1 << 16 : 0);
        int cull = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
        flags |= cull == GL11.GL_FRONT ? 128 : cull == GL11.GL_FRONT_AND_BACK ? 256 : 0;
        MASK.clear();
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, MASK);
        for (int i = 0; i < 4; i++) {
            flags |= MASK.get(i) == 0 ? 1 << (9 + i) : 0;
        }
        return flags;
    }
}
