/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.gl;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.ValueLayout;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import com.rustvulkan.NativeRender;

/**
 * Read-side indirection for GL state. In GL-less mode the native stub is the
 * only tracker: its per-thread context publishes every mutation into a shared
 * block ({@code gl_stub.rs}'s {@code GlBlock}) and these accessors read it
 * directly, replacing the {@link GlMirror} copies those calls used to feed.
 * With a real driver (the {@code gl} debug word or {@code -Drustvulkan.gl})
 * every accessor delegates to {@link GlMirror}, which GlStream still maintains
 * for the driver-stale/elision paths.
 *
 * <p>Only what the capture paths read lives here. Java-owned cold state —
 * {@code GlObjects.buffers}' VBO byte copies, the {@code fboColor} attachment
 * map, map-backed texenv pnames outside the dense table — lives on
 * {@link GlObjects} and keeps its GlStream feed in both modes.
 *
 * <p>Array accessors return shared scratch: contents are refreshed per call
 * and must not be retained across GL calls, the same contract the mirror's
 * stack-array accessors had.
 */
public final class GlState {

    /** Shared with {@link GlMirror}. */
    public static final int UNITS = GlMirror.UNITS;
    public static final int HOT_LEN = GlMirror.HOT_LEN;

    /** Must match {@code gl_stub.rs}'s {@code #[repr(C)] GlBlock} — change both
     * together (the tail pad rounds to the Rust struct's 8-byte alignment). */
    private static final StructLayout LAYOUT = MemoryLayout.structLayout(
            MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_INT).withName("state"),
            MemoryLayout.sequenceLayout(6, ValueLayout.JAVA_INT).withName("hotCaps"),
            MemoryLayout.sequenceLayout(UNITS, ValueLayout.JAVA_INT).withName("hotTex2d"),
            MemoryLayout.sequenceLayout(8, ValueLayout.JAVA_INT).withName("hotLights"),
            ValueLayout.JAVA_LONG.withName("version"),
            ValueLayout.JAVA_LONG.withName("stateVersion"),
            ValueLayout.JAVA_LONG.withName("matrixVersion"),
            ValueLayout.JAVA_LONG.withName("coldVersion"),
            ValueLayout.JAVA_LONG.withName("mvVersion"),
            ValueLayout.JAVA_LONG.withName("pjVersion"),
            MemoryLayout.sequenceLayout(UNITS, ValueLayout.JAVA_LONG).withName("texVersion"),
            ValueLayout.JAVA_INT.withName("activeUnit"),
            ValueLayout.JAVA_INT.withName("matrixMode"),
            ValueLayout.JAVA_INT.withName("program"),
            ValueLayout.JAVA_INT.withName("drawFbo"),
            ValueLayout.JAVA_INT.withName("readFbo"),
            ValueLayout.JAVA_INT.withName("boundArray"),
            ValueLayout.JAVA_INT.withName("boundElement"),
            ValueLayout.JAVA_INT.withName("shadeModel"),
            ValueLayout.JAVA_INT.withName("logicOp"),
            ValueLayout.JAVA_INT.withName("stackUnderflow"),
            MemoryLayout.paddingLayout(4),
            MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_FLOAT).withName("mvTop"),
            MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_FLOAT).withName("pjTop"),
            MemoryLayout.sequenceLayout(UNITS, MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_FLOAT)).withName("texTop"),
            MemoryLayout.sequenceLayout(UNITS, ValueLayout.JAVA_INT).withName("boundTex"),
            MemoryLayout.sequenceLayout(UNITS, ValueLayout.JAVA_INT).withName("texEnvMode"),
            MemoryLayout.sequenceLayout(UNITS, ValueLayout.JAVA_INT).withName("texEnvCombine"),
            MemoryLayout.sequenceLayout(UNITS, ValueLayout.JAVA_INT).withName("texEnvMask"),
            MemoryLayout.sequenceLayout(UNITS, MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT)).withName("texCoord"),
            MemoryLayout.sequenceLayout(UNITS, MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT)).withName("texEnvColor"),
            MemoryLayout.sequenceLayout(UNITS, MemoryLayout.sequenceLayout(27, ValueLayout.JAVA_INT)).withName("texEnvDense"),
            MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_INT).withName("scissorBox"),
            MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_INT).withName("viewport"),
            MemoryLayout.sequenceLayout(2, ValueLayout.JAVA_FLOAT).withName("depthRange"),
            MemoryLayout.paddingLayout(8),
            MemoryLayout.sequenceLayout(14, ValueLayout.JAVA_INT).withName("stencil"),
            MemoryLayout.paddingLayout(8),
            MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT)).withName("lightPos"),
            MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT)).withName("lightDiff"),
            MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT)).withName("lightAmb"),
            MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT).withName("lightModelAmb"),
            MemoryLayout.sequenceLayout(4, ValueLayout.JAVA_FLOAT).withName("emission"),
            MemoryLayout.paddingLayout(4));

    /** The block's byte size Java validates against {@code rv_gl_state_block_size}. */
    public static final long BYTE_SIZE = LAYOUT.byteSize();

    private static long off(String name) {
        return LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement(name));
    }

    private static final long STATE = off("state");
    private static final long CAPS = off("hotCaps");
    private static final long TEX2D = off("hotTex2d");
    private static final long LIGHTS_EN = off("hotLights");
    private static final long VERSION = off("version");
    private static final long STATE_VERSION = off("stateVersion");
    private static final long MATRIX_VERSION = off("matrixVersion");
    private static final long COLD_VERSION = off("coldVersion");
    private static final long MV_VERSION = off("mvVersion");
    private static final long PJ_VERSION = off("pjVersion");
    private static final long TEX_VERSION = off("texVersion");
    private static final long ACTIVE_UNIT = off("activeUnit");
    private static final long MATRIX_MODE = off("matrixMode");
    private static final long PROGRAM = off("program");
    private static final long DRAW_FBO = off("drawFbo");
    private static final long READ_FBO = off("readFbo");
    private static final long BOUND_ARRAY = off("boundArray");
    private static final long BOUND_ELEMENT = off("boundElement");
    private static final long SHADE_MODEL = off("shadeModel");
    private static final long LOGIC_OP = off("logicOp");
    private static final long UNDERFLOW = off("stackUnderflow");
    private static final long MV_TOP = off("mvTop");
    private static final long PJ_TOP = off("pjTop");
    private static final long TEX_TOP = off("texTop");
    private static final long BOUND_TEX = off("boundTex");
    private static final long TEX_ENV_MODE = off("texEnvMode");
    private static final long TEX_ENV_COMBINE = off("texEnvCombine");
    private static final long TEX_ENV_MASK = off("texEnvMask");
    private static final long TEX_COORD = off("texCoord");
    private static final long TEX_ENV_COLOR = off("texEnvColor");
    private static final long TEX_ENV_DENSE = off("texEnvDense");
    private static final long SCISSOR_BOX = off("scissorBox");
    private static final long VIEWPORT = off("viewport");
    private static final long DEPTH_RANGE = off("depthRange");
    private static final long STENCIL = off("stencil");
    private static final long LIGHT_POS = off("lightPos");
    private static final long LIGHT_DIFF = off("lightDiff");
    private static final long LIGHT_AMB = off("lightAmb");
    private static final long LIGHT_MODEL_AMB = off("lightModelAmb");
    private static final long EMISSION = off("emission");

    private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT;
    private static final ValueLayout.OfFloat F32 = ValueLayout.JAVA_FLOAT;
    private static final ValueLayout.OfLong I64 = ValueLayout.JAVA_LONG;

    /** Null until {@link #attach} hands the block over (stub mode only). */
    private static MemorySegment seg;

    /** Scratch arrays: filled per accessor call, never retained by the caller. */
    private static final int[] STATE_SCRATCH = new int[16];
    private static final float[] MV_SCRATCH = new float[16];
    private static final float[] PJ_SCRATCH = new float[16];
    private static final float[][] TEX_SCRATCH = new float[UNITS][16];
    private static final int[] SCISSOR_SCRATCH = new int[4];
    private static final int[] VIEWPORT_SCRATCH = new int[4];
    private static final int[] STENCIL_SCRATCH = new int[14];
    private static final float[] DEPTH_SCRATCH = new float[2];
    private static final float[][] TEXCOORD_SCRATCH = new float[UNITS][4];
    private static final float[][] TEXENVCOLOR_SCRATCH = new float[UNITS][4];
    private static final float[] LIGHT_MODEL_SCRATCH = new float[4];
    private static final float[][] LIGHT_POS_SCRATCH = new float[2][4];
    private static final float[][] LIGHT_DIFF_SCRATCH = new float[2][4];
    private static final float[][] LIGHT_AMB_SCRATCH = new float[2][4];
    private static final float[] EMISSION_SCRATCH = new float[4];

    private GlState() {
    }

    /** Hands the published block over; called by {@code GlStub.install} once
     * {@code rv_gl_state_block} has marked this thread's context as the
     * publisher. No-op until the native block exists. */
    public static void attach() {
        seg = NativeRender.glState();
    }

    /** True when reads come from the native block (GL-less mode). */
    public static boolean block() {
        return seg != null;
    }

    // ----- packed draw state -------------------------------------------------

    /** The 16-word draw-state block; scratch copy, do not retain. */
    public static int[] state() {
        if (seg == null) {
            return GlMirror.STATE;
        }
        MemorySegment.copy(seg, I32, STATE, STATE_SCRATCH, 0, 16);
        return STATE_SCRATCH;
    }

    /** {@link GlMirror#hotSnapshot}: the contiguous state/caps/enables words. */
    public static void hotSnapshot(int[] out) {
        if (seg == null) {
            GlMirror.hotSnapshot(out);
            return;
        }
        MemorySegment.copy(seg, I32, STATE, out, 0, HOT_LEN);
    }

    public static long version() {
        return seg == null ? GlMirror.version : seg.get(I64, VERSION);
    }

    public static long stateVersion() {
        return seg == null ? GlMirror.stateVersion : seg.get(I64, STATE_VERSION);
    }

    public static long matrixVersion() {
        return seg == null ? GlMirror.matrixVersion : seg.get(I64, MATRIX_VERSION);
    }

    /** Modelview-top mutation version. The mirror fallback uses its coarser all-op
     * version: correct but less reuseful outside GL-less mode. */
    public static long modelviewVersion() {
        return seg == null ? GlMirror.version : seg.get(I64, MV_VERSION);
    }

    /** GL_TEXTURE matrix-top mutation version for one unit. */
    public static long textureMatrixVersion(int unit) {
        return seg == null ? GlMirror.textureMatrixVersion : seg.get(I64, TEX_VERSION + 8L * unit);
    }

    public static long coldVersion() {
        return seg == null ? GlMirror.coldVersion : seg.get(I64, COLD_VERSION);
    }

    // ----- capability flags --------------------------------------------------

    private static boolean cap(int i) {
        return seg == null ? capMirror(i) : seg.get(I32, CAPS + 4L * i) != 0;
    }

    private static boolean capMirror(int i) {
        return switch (i) {
            case 0 -> GlMirror.scissorTest;
            case 1 -> GlMirror.stencilTest;
            case 2 -> GlMirror.normalize;
            case 3 -> GlMirror.rescaleNormal;
            case 4 -> GlMirror.colorMaterial;
            default -> GlMirror.logicEnabled;
        };
    }

    public static boolean scissorTest() {
        return cap(0);
    }

    public static boolean stencilTest() {
        return cap(1);
    }

    public static boolean normalize() {
        return cap(2);
    }

    public static boolean rescaleNormal() {
        return cap(3);
    }

    public static boolean colorMaterial() {
        return cap(4);
    }

    public static boolean logicEnabled() {
        return cap(5);
    }

    public static int logicOp() {
        return seg == null ? GlMirror.logicOp : seg.get(I32, LOGIC_OP);
    }

    public static boolean lightEnabled(int l) {
        return seg == null ? GlMirror.lightEnabled[l] : seg.get(I32, LIGHTS_EN + 4L * l) != 0;
    }

    /** {@link GlMirror#capIs}: the redundancy check the emit-gated wrappers use —
     * reads the block in stub mode, the mirror in real-GL. */
    public static boolean capIs(int cap, boolean on) {
        if (seg == null) {
            return GlMirror.capIs(cap, on);
        }
        int bit = switch (cap) {
            case org.lwjgl.opengl.GL11.GL_CULL_FACE -> 1;
            case org.lwjgl.opengl.GL11.GL_DEPTH_TEST -> 2;
            case org.lwjgl.opengl.GL11.GL_BLEND -> 8;
            case org.lwjgl.opengl.GL11.GL_LIGHTING -> 16;
            case org.lwjgl.opengl.GL11.GL_ALPHA_TEST -> 32;
            case org.lwjgl.opengl.GL11.GL_FOG -> 1 << 13;
            case org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_FILL -> 1 << 14;
            case org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_LINE -> 1 << 15;
            case org.lwjgl.opengl.GL11.GL_POLYGON_OFFSET_POINT -> 1 << 16;
            default -> 0;
        };
        if (bit != 0) {
            return ((seg.get(I32, STATE) & bit) != 0) == on;
        }
        return switch (cap) {
            case org.lwjgl.opengl.GL11.GL_SCISSOR_TEST -> scissorTest() == on;
            case org.lwjgl.opengl.GL11.GL_STENCIL_TEST -> stencilTest() == on;
            case org.lwjgl.opengl.GL11.GL_NORMALIZE -> normalize() == on;
            case 0x803A -> rescaleNormal() == on;
            case org.lwjgl.opengl.GL11.GL_COLOR_MATERIAL -> colorMaterial() == on;
            case org.lwjgl.opengl.GL11.GL_COLOR_LOGIC_OP -> logicEnabled() == on;
            case org.lwjgl.opengl.GL11.GL_TEXTURE_2D -> texture2d(activeUnit()) == on;
            default -> cap >= org.lwjgl.opengl.GL11.GL_LIGHT0 && cap <= org.lwjgl.opengl.GL11.GL_LIGHT7
                    && lightEnabled(cap - org.lwjgl.opengl.GL11.GL_LIGHT0) == on;
        };
    }

    /** {@link GlMirror#depthWriteIs}: the packed depth-write bit. */
    public static boolean depthWriteIs(boolean write) {
        if (seg == null) {
            return GlMirror.depthWriteIs(write);
        }
        return ((seg.get(I32, STATE) & 4) != 0) == write;
    }

    public static int shadeModel() {
        return seg == null ? GlMirror.shadeModel : seg.get(I32, SHADE_MODEL);
    }

    // ----- bindings ----------------------------------------------------------

    public static int activeUnit() {
        return seg == null ? GlMirror.activeUnit : seg.get(I32, ACTIVE_UNIT);
    }

    public static int boundTexture(int unit) {
        return seg == null ? GlMirror.boundTexture[unit] : seg.get(I32, BOUND_TEX + 4L * unit);
    }

    public static boolean texture2d(int unit) {
        return seg == null ? GlMirror.texture2d[unit] : seg.get(I32, TEX2D + 4L * unit) != 0;
    }

    public static int boundArrayBuffer() {
        return seg == null ? GlObjects.boundArrayBuffer : seg.get(I32, BOUND_ARRAY);
    }

    public static int boundElementBuffer() {
        return seg == null ? GlObjects.boundElementBuffer : seg.get(I32, BOUND_ELEMENT);
    }

    /** {@code GlProxy}'s saved element-buffer restore: a real rebind on the stub
     * (its binding IS the tracked state), the mirror's direct write in driver
     * mode where the GL-side binding never moved. */
    public static void restoreElementBuffer(int id) {
        if (seg == null) {
            GlObjects.boundElementBuffer = id;
        } else {
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, id);
        }
    }

    public static int drawFramebuffer() {
        return seg == null ? GlObjects.drawFramebuffer : seg.get(I32, DRAW_FBO);
    }

    public static int readFramebuffer() {
        return seg == null ? GlObjects.readFramebuffer : seg.get(I32, READ_FBO);
    }

    public static int program() {
        return seg == null ? GlMirror.program : seg.get(I32, PROGRAM);
    }

    // ----- matrices ----------------------------------------------------------

    public static int matrixMode() {
        return seg == null ? GlMirror.matrixMode : seg.get(I32, MATRIX_MODE);
    }

    /** Live per-frame flag: set on an underflowed pop, cleared by the camera. */
    public static boolean stackUnderflow() {
        return seg == null ? GlMirror.stackUnderflow : seg.get(I32, UNDERFLOW) != 0;
    }

    public static void clearStackUnderflow() {
        GlMirror.stackUnderflow = false;
        if (seg != null) {
            seg.set(I32, UNDERFLOW, 0);
        }
    }

    public static float[] modelview() {
        if (seg == null) {
            return GlMirror.modelview();
        }
        MemorySegment.copy(seg, F32, MV_TOP, MV_SCRATCH, 0, 16);
        return MV_SCRATCH;
    }

    public static float[] projection() {
        if (seg == null) {
            return GlMirror.projection();
        }
        MemorySegment.copy(seg, F32, PJ_TOP, PJ_SCRATCH, 0, 16);
        return PJ_SCRATCH;
    }

    public static float[] textureMatrix(int unit) {
        if (seg == null) {
            return GlMirror.textureMatrix(unit);
        }
        float[] out = TEX_SCRATCH[unit];
        MemorySegment.copy(seg, F32, TEX_TOP + 64L * unit, out, 0, 16);
        return out;
    }

    // ----- raster state --------------------------------------------------------

    public static int[] scissorBox() {
        if (seg == null) {
            return GlMirror.scissorBox;
        }
        MemorySegment.copy(seg, I32, SCISSOR_BOX, SCISSOR_SCRATCH, 0, 4);
        return SCISSOR_SCRATCH;
    }

    public static int[] viewport() {
        if (seg == null) {
            return GlMirror.viewport;
        }
        MemorySegment.copy(seg, I32, VIEWPORT, VIEWPORT_SCRATCH, 0, 4);
        return VIEWPORT_SCRATCH;
    }

    public static float depthRange(int i) {
        return seg == null ? GlMirror.depthRange[i] : seg.get(F32, DEPTH_RANGE + 4L * i);
    }

    /** Front then back: func, ref, valueMask, writeMask, fail, zfail, zpass. */
    public static int[] stencil() {
        if (seg == null) {
            return GlMirror.stencil;
        }
        MemorySegment.copy(seg, I32, STENCIL, STENCIL_SCRATCH, 0, 14);
        return STENCIL_SCRATCH;
    }

    // ----- texture unit state ------------------------------------------------

    /** The unit's current texture coordinates; scratch copy. */
    public static float[] texCoord(int unit) {
        if (seg == null) {
            return GlMirror.texCoord[unit];
        }
        float[] out = TEXCOORD_SCRATCH[unit];
        MemorySegment.copy(seg, F32, TEX_COORD + 16L * unit, out, 0, 4);
        return out;
    }

    public static int texEnvMode(int unit) {
        return seg == null ? GlMirror.texEnvMode[unit] : seg.get(I32, TEX_ENV_MODE + 4L * unit);
    }

    public static int texEnvCombineRgb(int unit) {
        return seg == null ? GlMirror.texEnvCombineRgb[unit]
                : seg.get(I32, TEX_ENV_COMBINE + 4L * unit);
    }

    public static float[] texEnvColor(int unit) {
        if (seg == null) {
            return GlMirror.texEnvColor[unit];
        }
        float[] out = TEXENVCOLOR_SCRATCH[unit];
        MemorySegment.copy(seg, F32, TEX_ENV_COLOR + 16L * unit, out, 0, 4);
        return out;
    }

    /** Dense slot for the fixed texenv pname set, or -1 — same table as
     * {@code GlMirror.texEnvSlot}. */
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

    /** Slotted pnames come from the block's dense table; pnames outside it only
     * exist on {@code GlMirror.texEnvParams}, which no capture read probes. */
    public static int texEnvInt(int unit, int pname, int def) {
        if (seg == null) {
            return GlMirror.texEnvInt(unit, pname, def);
        }
        int slot = texEnvSlot(pname);
        if (slot < 0) {
            return def;
        }
        return (seg.get(I32, TEX_ENV_MASK + 4L * unit) & (1 << slot)) != 0
                ? seg.get(I32, TEX_ENV_DENSE + 108L * unit + 4L * slot) : def;
    }

    public static float texEnvFloat(int unit, int pname, float def) {
        if (seg == null) {
            return GlMirror.texEnvFloat(unit, pname, def);
        }
        int slot = texEnvSlot(pname);
        if (slot < 0) {
            return def;
        }
        return (seg.get(I32, TEX_ENV_MASK + 4L * unit) & (1 << slot)) != 0
                ? Float.intBitsToFloat(seg.get(I32, TEX_ENV_DENSE + 108L * unit + 4L * slot)) : def;
    }

    // ----- lighting ------------------------------------------------------------

    public static float[] lightPosition(int light) {
        if (seg == null) {
            return GlMirror.lightPosition[light];
        }
        float[] out = LIGHT_POS_SCRATCH[light];
        MemorySegment.copy(seg, F32, LIGHT_POS + 16L * light, out, 0, 4);
        return out;
    }

    public static float[] lightDiffuse(int light) {
        if (seg == null) {
            return GlMirror.lightDiffuse[light];
        }
        float[] out = LIGHT_DIFF_SCRATCH[light];
        MemorySegment.copy(seg, F32, LIGHT_DIFF + 16L * light, out, 0, 4);
        return out;
    }

    public static float[] lightAmbient(int light) {
        if (seg == null) {
            return GlMirror.lightAmbient[light];
        }
        float[] out = LIGHT_AMB_SCRATCH[light];
        MemorySegment.copy(seg, F32, LIGHT_AMB + 16L * light, out, 0, 4);
        return out;
    }

    public static float[] lightModelAmbient() {
        if (seg == null) {
            return GlMirror.lightModelAmbient;
        }
        MemorySegment.copy(seg, F32, LIGHT_MODEL_AMB, LIGHT_MODEL_SCRATCH, 0, 4);
        return LIGHT_MODEL_SCRATCH;
    }

    public static float[] emission() {
        if (seg == null) {
            return GlMirror.emission;
        }
        MemorySegment.copy(seg, F32, EMISSION, EMISSION_SCRATCH, 0, 4);
        return EMISSION_SCRATCH;
    }

}
