/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.gl;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import com.rustvulkan.GuiCapture;
import com.rustvulkan.RustVulkanMod;

import org.lwjgl.opengl.ARBMultitexture;
import org.lwjgl.opengl.EXTBlendFuncSeparate;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.glu.Project;

/**
 * Forwards GL state calls to the real driver and mirrors them in {@link GlMirror}. The
 * draw-state block calls (ops 1..13) are additionally recorded as deltas for Rust's
 * {@code gl_state} mirror; every other tracked call updates the Java mirror only — the
 * capture probes and records read it instead of querying the driver.
 *
 * <p>Stream deltas collect in {@code pending} and are written ahead of the next feed
 * record ({@code FeedBuffer.begin}). A snapshot of the real state at each frame start
 * bounds drift; {@code GlMirror.resync} does the same for the whole mirrored surface.
 * Client thread only: calls from other threads (splash, loaders) pass straight through.
 *
 * <p>Display lists: calls recorded under {@code glNewList(GL_COMPILE)} do not execute, so
 * they buffer per list instead of touching the mirror; {@link #replayList} applies them
 * when the list is invoked, before the capture path writes its call record.
 */
public final class GlStream {

    public static final int OP_ENABLE = 2;
    public static final int OP_DISABLE = 3;
    public static final int OP_BLEND_FUNC = 4;
    public static final int OP_BLEND_EQUATION = 5;
    public static final int OP_DEPTH_FUNC = 6;
    public static final int OP_DEPTH_MASK = 7;
    public static final int OP_ALPHA_FUNC = 8;
    public static final int OP_CULL_FACE = 9;
    public static final int OP_FRONT_FACE = 10;
    public static final int OP_COLOR_MASK = 11;
    public static final int OP_POLYGON_OFFSET = 12;
    public static final int OP_BLEND_COLOR = 13;
    /** Mirror-only op (past the {@link #emit} Rust-stream cutoff): glLogicOp. */
    public static final int OP_LOGIC_OP = 14;

    /** Mirror-only ops (buffered for list replay; {@code GlMirror.applyOp} dispatches). */
    static final int MOP_MATRIX_MODE = 20;
    static final int MOP_PUSH_MATRIX = 21;
    static final int MOP_POP_MATRIX = 22;
    static final int MOP_LOAD_IDENTITY = 23;
    static final int MOP_LOAD_MATRIX = 24;
    static final int MOP_MULT_MATRIX = 25;
    static final int MOP_TRANSLATE = 26;
    static final int MOP_ROTATE = 27;
    static final int MOP_SCALE = 28;
    static final int MOP_ORTHO = 29;
    static final int MOP_FRUSTUM = 30;
    static final int MOP_ACTIVE_TEXTURE = 31;
    /** Package-visible for {@link GuiCapture#onStateOp}'s glyph-run flush. */
    public static final int MOP_BIND_TEXTURE = 32;
    static final int MOP_SHADE_MODEL = 33;
    static final int MOP_SCISSOR = 34;
    static final int MOP_VIEWPORT = 35;
    static final int MOP_DEPTH_RANGE = 36;
    static final int MOP_STENCIL_FUNC = 37;
    static final int MOP_STENCIL_OP = 38;
    static final int MOP_STENCIL_MASK = 39;
    static final int MOP_STENCIL_FUNC_SEP = 40;
    static final int MOP_STENCIL_OP_SEP = 41;
    static final int MOP_STENCIL_MASK_SEP = 42;
    static final int MOP_TEXENV_I = 43;
    static final int MOP_TEXENV_FV = 44;
    static final int MOP_LIGHT = 45;
    static final int MOP_LIGHT_MODEL = 46;
    static final int MOP_MATERIAL = 47;
    static final int MOP_TEX_COORD = 48;
    static final int MOP_MULTI_TEX_COORD = 49;
    static final int MOP_GLU_PERSPECTIVE = 50;
    static final int MOP_USE_PROGRAM = 51;
    static final int MOP_CALL_LIST = 52;
    /** Bulk resync op — currently un-emitted (attrib ops carry their own codes),
     * kept so a buffered list holding an old opcode still replays. */
    static final int MOP_RESYNC = 53;
    /** Package-visible for {@code MirrorBridgeCheck}'s recorded-op dispatch checks. */
    public static final int MOP_PUSH_ATTRIB = 54;
    public static final int MOP_POP_ATTRIB = 55;

    /** Argument scratch for {@link #emit}; args start at index 2. Single thread only. */
    private static final int[] OUT = new int[18];

    private static boolean enabled = true;
    /** Real-GL execution gate: while a suppressed onscreen scope runs, draw-only
     * state calls still feed the mirror but skip the driver — the hidden GL
     * framebuffer is masked anyway, so executing them is pure waste. Calls a
     * readback or offscreen pass depends on (texture binds/units, viewport,
     * attrib save/restore, list ops) stay unconditional. Set by
     * {@link com.rustvulkan.GuiCapture} at scope transitions; client thread only. */
    private static boolean elide;
    /** Sticky once any call was elided: nothing pushes the mirror's logical
     * state back to the driver, so driver state stays deliberately diverged
     * forever after. {@link GlMirror#resync} pulls driver→mirror and must never
     * run again; {@link GlMirror#verify} can then only check the fields that are
     * never elided (bindings, active unit, viewport). */
    private static boolean driverStale;

    /** Called by {@link com.rustvulkan.GuiCapture} when a suppression scope or
     * its offscreen/compile conditions change. */
    public static void setElide(boolean on) {
        elide = on;
    }

    /** True once elision has left real driver state behind the mirror for good.
     * Never in GL-less mode: nothing is elided there, so the stub stays exact and
     * resync reads it like a driver. */
    public static boolean driverStale() {
        return driverStale;
    }

    /** Emit-covered calls in GL-less mode skip the head-of-wrapper stub call: the
     * op reaches the stub from {@link #emit}/{@code direct} at mirror-apply time
     * instead, so {@link GuiCapture#onStateOp} flushes read the same pre-op state
     * the mirror lag always gave them (the block used to publish the
     * already-applied op, so pending glyph/rect runs captured the *next*
     * texture — garbled font/logo). Non-emit calls (uploads, draws, queries)
     * keep forwarding immediately through {@link #realGl}. */
    public static boolean deferred() {
        return com.rustvulkan.GlStub.on && live();
    }

    /** Whether the wrapper's call should hit the real driver. */
    private static boolean realGl() {
        // GL-less: the "driver" is the native stub — every call is a cheap no-op
        // there, and forwarding all of them keeps its query answers consistent.
        // GL_COMPILE records ops for call-time replay instead of executing, and
        // the stub must follow that timing like the mirror does — transform-time
        // values (light positions bake the modelview at apply time) otherwise
        // capture the compile-time matrix and diverge permanently.
        if (!elide || com.rustvulkan.GlStub.on) {
            return !com.rustvulkan.GlStub.on || compileList == 0 || compileExec;
        }
        // Shared-context threads aren't captured and aren't suppressed — they keep real GL.
        if (owner != null && Thread.currentThread() != owner) {
            return true;
        }
        driverStale = true;
        return false;
    }

    /** Runtime-bound GL entry point for LWJGL2-era spellings the compile classpath
     * doesn't carry (e.g. {@code glVertexPointer(size, stride, buffer)}): a caller's
     * own descriptor proves the runtime overload exists, so bind + forward mirrors
     * {@link com.rustvulkan.GlProxy}'s tolerant lookup. */
    private static java.lang.invoke.MethodHandle glBind(String name, Class<?>... params) {
        return glBind("org.lwjgl.opengl.GL11", name, params);
    }

    private static java.lang.invoke.MethodHandle glBind(String cls, String name,
            Class<?>... params) {
        try {
            return java.lang.invoke.MethodHandles.publicLookup().findStatic(
                    Class.forName(cls), name,
                    java.lang.invoke.MethodType.methodType(void.class, params));
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean fwdFailed;

    private static void fwd(java.lang.invoke.MethodHandle h, Object... args) {
        if (h == null) {
            return;
        }
        try {
            h.invokeWithArguments(args);
        } catch (Throwable t) {
            if (!fwdFailed) {
                fwdFailed = true;
                RustVulkanMod.LOGGER.warn("[rustvulkan] gl forward failed once: {}", t.toString());
            }
        }
    }

    private static Thread owner;

    // Display-list op buffering: calls recorded under GL_COMPILE don't execute, so they
    // apply to the mirror (and stream) at call time instead of compile time.
    private static int compileList;
    private static boolean compileExec;
    private static int[] listBuf = new int[256];
    private static int listLen;
    private static int skipReplay = -1;
    private static int replayDepth;
    private static final Map<Integer, int[]> LIST_OPS = new HashMap<>();

    // ----- real stack depths --------------------------------------------------
    /** Mode the driver last really received — suppressed {@code glMatrixMode} calls
     * never reach it, and a real {@code glPopAttrib} can restore whatever the saved
     * attrib held, so {@link #glPopAttrib} re-reads it after executing. */
    private static int realMode = GL11.GL_MODELVIEW;
    /** Pushes that actually executed on the owner context, per real stack
     * (MODELVIEW/PROJECTION/TEXTURE/COLOR). Elided calls never reach the driver and
     * GL_COMPILE records instead of executing, so neither counts — but a scope or
     * offscreen transition mid pair can still let a real pop meet a stack whose
     * partner push never ran. The count skips that pop instead of raising
     * GL_STACK_UNDERFLOW; the bounded report names the path. */
    private static final int[] realDepth = new int[4];
    private static int realAttribDepth;
    private static int underflowSkips;
    private static long underflowLogNext;

    private static int stackSlot(int mode) {
        return switch (mode) {
            case GL11.GL_MODELVIEW -> 0;
            case GL11.GL_PROJECTION -> 1;
            case GL11.GL_TEXTURE -> 2;
            case GL11.GL_COLOR -> 3;
            default -> -1;
        };
    }

    /** Whether a stack op on this thread executes on the owner context now —
     * inside {@code glNewList(GL_COMPILE)} the driver records instead. */
    private static boolean execNow() {
        return live() && (compileList == 0 || compileExec);
    }

    /** The partner push was elided or recorded, so the stack is already what the
     * pop expected: skip the real call and report the unbalanced path, bounded. */
    private static void underflowSkip(String what) {
        underflowSkips++;
        long now = System.nanoTime();
        if (underflowSkips <= 3 || now >= underflowLogNext) {
            underflowLogNext = now + 5_000_000_000L;
            RustVulkanMod.LOGGER.warn("GL {} underflow skipped #{}"
                            + " (mode={}, depths={}, attrib={}, elide={}, dropping={}, compile={})",
                    what, underflowSkips, realMode, Arrays.toString(realDepth),
                    realAttribDepth, elide, GuiCapture.dropping(), compileList,
                    new Throwable("unbalanced stack call"));
        }
    }

    /** {@link GlMirror#resync} re-reads these whenever it anchors the mirror —
     * untracked transitions (an attrib restore, a call the transformer can't see)
     * re-anchor the counts instead of drifting the guard. */
    static void noteStacks(int mode, int modelview, int projection, int texture, int attrib) {
        realMode = mode;
        realDepth[0] = modelview;
        realDepth[1] = projection;
        realDepth[2] = texture;
        realAttribDepth = attrib;
    }

    private GlStream() {
    }

    /** Whether the mirror is valid for this thread (after the first frame-start snapshot). */
    public static boolean live() {
        return enabled && owner == Thread.currentThread();
    }

    /** Frame counter for the resync stride — starts at -1 so the very first frame resyncs. */
    private static int resyncFrame = -1;

    /** Render-tick START: claims the client thread and restarts the stream from the real state.
     * Resync re-reads ~150 driver values to bound drift from calls the transformer cannot
     * see — at ~1k fps that runs ~50k queries/sec, dwarfing every other capture cost. Every
     * mirrored field is updated continuously by tracked ops, so the drift bound can stride:
     * a full resync every 8th frame keeps untracked changes within ~9 ms at high fps while
     * tracked calls (the overwhelming majority) stay exact each frame. Resync self-guards
     * on {@link #driverStale}: once suppression elides driver calls the mirror is the
     * logical truth and driver→mirror copies would corrupt it. */
    public static void beginFrame() {
        if (!enabled) {
            return;
        }
        owner = Thread.currentThread();
        if (++resyncFrame % 8 == 0) {
            if (!com.rustvulkan.GlStub.on) {
                GlMirror.resync();
            }
        }
    }

    // ----- emit: stub/mirror apply + list-aware --------------------------------

    /** Applies {@code OUT}'s op ({@code OUT[0..1]} unused — args at index 2) to the
     * state tracker (stub in GL-less mode, {@link GlMirror} in real-GL). Inside a
     * list compile the op is buffered for replay instead (plus applied immediately
     * for COMPILE_AND_EXECUTE). */
    private static void emit(int op, int argc) {
        // A pending glyph run predates this state change: flush it so its record
        // carries the state the glyphs were emitted under (renderStringAtPos moves
        // posX/posY in Java — ops only run between strings or on page binds).
        GuiCapture.onStateOp(op, OUT, 2);
        if (compileList != 0) {
            if (listLen + 2 + argc > listBuf.length) {
                listBuf = Arrays.copyOf(listBuf, Math.max(listBuf.length * 2, listLen + 2 + argc));
            }
            listBuf[listLen++] = op;
            listBuf[listLen++] = argc;
            System.arraycopy(OUT, 2, listBuf, listLen, argc);
            listLen += argc;
            if (!compileExec) {
                return;
            }
        }
        if (!com.rustvulkan.GlStub.on) {
            GlMirror.applyOp(op, OUT, 2);
        }
        if (com.rustvulkan.GlStub.on) {
            stubOp(op, OUT, 2);
        }
    }

    private static void emit0(int op) {
        emit(op, 0);
    }

    /** Hot-path dispatch for the commonest ops: outside a list compile (which records
     * ops for replay) and the verify stream, emit only flushes pending GUI batches and
     * applies the op — so the wrapper calls the mirror setter itself (which bumps the
     * right versions) instead of packing arguments through applyOp's switch. Returns
     * false when the generic path is needed. Not for ops whose flush reads OUT args
     * (texture binds). */
    private static boolean direct(int op) {
        if (compileList != 0) {
            return false;
        }
        GuiCapture.onStateOp(op, OUT, 2);
        return true;
    }

    private static void emit1(int op, int a) {
        OUT[2] = a;
        emit(op, 1);
    }

    private static void emit2(int op, int a, int b) {
        OUT[2] = a;
        OUT[3] = b;
        emit(op, 2);
    }

    private static void emit4(int op, int a, int b, int c, int d) {
        OUT[2] = a;
        OUT[3] = b;
        OUT[4] = c;
        OUT[5] = d;
        emit(op, 4);
    }

    private static void emit6(int op, int a, int b, int c, int d, int e, int f) {
        OUT[2] = a;
        OUT[3] = b;
        OUT[4] = c;
        OUT[5] = d;
        OUT[6] = e;
        OUT[7] = f;
        emit(op, 6);
    }

    private static void emit16(int op, FloatBuffer m) {
        for (int i = 0; i < 16; i++) {
            OUT[2 + i] = Float.floatToRawIntBits(m.get(m.position() + i));
        }
        emit(op, 16);
    }

    // ----- display-list replay ------------------------------------------------------------

    /** Applies a compiled list's recorded calls to the state tracker, then marks
     * the real {@code glCallList} that follows so it doesn't replay a second time.
     * Called by the capture paths before they write the call record. */
    public static void replayList(int list) {
        if (skipReplay == list) {
            return; // a second capture path seeing the same call must not re-apply it
        }
        skipReplay = list;
        int[] buffered = LIST_OPS.get(list);
        if (buffered != null) {
            replay(buffered);
        }
    }

    private static void replay(int[] buffered) {
        if (++replayDepth > 8) {
            replayDepth--;
            return;
        }
        int at = 0;
        while (at + 1 < buffered.length) {
            int op = buffered[at];
            int argc = buffered[at + 1];
            if (at + 2 + argc > buffered.length) {
                break;
            }
            if (op == MOP_CALL_LIST) {
                int[] nested = LIST_OPS.get(buffered[at + 2]);
                if (nested != null) {
                    replay(nested);
                }
            } else {
                GuiCapture.onStateOp(op, buffered, at + 2);
                if (!com.rustvulkan.GlStub.on) {
                    GlMirror.applyOp(op, buffered, at + 2);
                }
                if (com.rustvulkan.GlStub.on) {
                    stubOp(op, buffered, at + 2);
                }
            }
            at += 2 + argc;
        }
        replayDepth--;
    }

    /** Replays a buffered list op as the real GL call it records. In GL-less mode the
     * stub is the state tracker, so replayed ops must reach it the way they reach the
     * mirror — with call-time arguments and the call-time matrix for transform-time
     * values (light position), not baked at compile time. */
    private static void stubOp(int op, int[] buf, int at) {
        switch (op) {
            case OP_ENABLE -> GL11.glEnable(buf[at]);
            case OP_DISABLE -> GL11.glDisable(buf[at]);
            case OP_BLEND_FUNC -> GL14.glBlendFuncSeparate(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case OP_BLEND_EQUATION -> GL20.glBlendEquationSeparate(buf[at], buf[at + 1]);
            case OP_DEPTH_FUNC -> GL11.glDepthFunc(buf[at]);
            case OP_DEPTH_MASK -> GL11.glDepthMask(buf[at] != 0);
            case OP_ALPHA_FUNC -> GL11.glAlphaFunc(buf[at], f(buf[at + 1]));
            case OP_CULL_FACE -> GL11.glCullFace(buf[at]);
            case OP_FRONT_FACE -> GL11.glFrontFace(buf[at]);
            case OP_COLOR_MASK -> GL11.glColorMask(buf[at] != 0, buf[at + 1] != 0, buf[at + 2] != 0, buf[at + 3] != 0);
            case OP_POLYGON_OFFSET -> GL11.glPolygonOffset(f(buf[at]), f(buf[at + 1]));
            case OP_LOGIC_OP -> GL11.glLogicOp(buf[at]);
            case OP_BLEND_COLOR -> GL14.glBlendColor(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case MOP_MATRIX_MODE -> GL11.glMatrixMode(buf[at]);
            case MOP_PUSH_MATRIX -> GL11.glPushMatrix();
            case MOP_POP_MATRIX -> GL11.glPopMatrix();
            case MOP_LOAD_IDENTITY -> GL11.glLoadIdentity();
            case MOP_LOAD_MATRIX -> GL11.glLoadMatrixf(floats(buf, at, 16));
            case MOP_MULT_MATRIX -> GL11.glMultMatrixf(floats(buf, at, 16));
            case MOP_TRANSLATE -> GL11.glTranslatef(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]));
            case MOP_ROTATE -> GL11.glRotatef(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case MOP_SCALE -> GL11.glScalef(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]));
            case MOP_ORTHO -> GL11.glOrtho(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]), f(buf[at + 4]), f(buf[at + 5]));
            case MOP_FRUSTUM -> GL11.glFrustum(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]), f(buf[at + 4]), f(buf[at + 5]));
            case MOP_GLU_PERSPECTIVE -> org.lwjgl.util.glu.Project.gluPerspective(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case MOP_ACTIVE_TEXTURE -> GL13.glActiveTexture(buf[at]);
            case MOP_BIND_TEXTURE -> GL11.glBindTexture(buf[at], buf[at + 1]);
            case MOP_SHADE_MODEL -> GL11.glShadeModel(buf[at]);
            case MOP_SCISSOR -> GL11.glScissor(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case MOP_VIEWPORT -> GL11.glViewport(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case MOP_DEPTH_RANGE -> GL11.glDepthRange(f(buf[at]), f(buf[at + 1]));
            case MOP_STENCIL_FUNC -> GL11.glStencilFunc(buf[at], buf[at + 1], buf[at + 2]);
            case MOP_STENCIL_OP -> GL11.glStencilOp(buf[at], buf[at + 1], buf[at + 2]);
            case MOP_STENCIL_MASK -> GL11.glStencilMask(buf[at]);
            case MOP_STENCIL_FUNC_SEP -> GL20.glStencilFuncSeparate(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case MOP_STENCIL_OP_SEP -> GL20.glStencilOpSeparate(buf[at], buf[at + 1], buf[at + 2], buf[at + 3]);
            case MOP_STENCIL_MASK_SEP -> GL20.glStencilMaskSeparate(buf[at], buf[at + 1]);
            case MOP_TEXENV_I -> {
                int pname = buf[at + 1];
                // Same call kind the mirror applies, so the stub's dense-slot
                // encoding (int bits vs float bits) stays identical.
                if (pname == GL13.GL_RGB_SCALE || pname == GL13.GL_ALPHA_SCALE) {
                    GL11.glTexEnvf(buf[at], pname, f(buf[at + 2]));
                } else {
                    GL11.glTexEnvi(buf[at], pname, buf[at + 2]);
                }
            }
            case MOP_TEXENV_FV -> GL11.glTexEnvfv(buf[at], buf[at + 1], floats(buf, at + 2, 4));
            case MOP_LIGHT -> GL11.glLightfv(buf[at], buf[at + 1], floats(buf, at + 2, 4));
            case MOP_LIGHT_MODEL -> GL11.glLightModelfv(buf[at + 1], floats(buf, at + 2, 4));
            case MOP_MATERIAL -> GL11.glMaterialfv(buf[at], buf[at + 1], floats(buf, at + 2, 4));
            case MOP_TEX_COORD -> GL11.glTexCoord4f(f(buf[at]), f(buf[at + 1]), f(buf[at + 2]), f(buf[at + 3]));
            case MOP_MULTI_TEX_COORD -> GL13.glMultiTexCoord2f(buf[at], f(buf[at + 1]), f(buf[at + 2]));
            case MOP_USE_PROGRAM -> GL20.glUseProgram(buf[at]);
            case MOP_PUSH_ATTRIB -> GL11.glPushAttrib(buf[at]);
            case MOP_POP_ATTRIB -> GL11.glPopAttrib();
            default -> { }
        }
    }

    /** int-bits args back into a scratch FloatBuffer for the vector entry points. */
    private static FloatBuffer floats(int[] buf, int at, int n) {
        STUB_FLOATS.clear();
        for (int i = 0; i < n; i++) {
            STUB_FLOATS.put(i, f(buf[at + i]));
        }
        return STUB_FLOATS;
    }

    private static float f(int bits) {
        return Float.intBitsToFloat(bits);
    }

    private static final FloatBuffer STUB_FLOATS =
            org.lwjgl.BufferUtils.createFloatBuffer(16);

    // ----- wrappers: names and descriptors match GlStreamTable ------------------------------

    public static void glEnable(int cap) {
        if (realGl() && !deferred()) GL11.glEnable(cap);
        // Redundant (outside list compiles, which record ops for replay): no mirror
        // change, no version bump, no GUI batch flush.
        if (live() && (compileList != 0 || !GlState.capIs(cap, true))) {
            if (direct(OP_ENABLE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.enable(cap);
                if (com.rustvulkan.GlStub.on) GL11.glEnable(cap);
            } else {
                emit1(OP_ENABLE, cap);
            }
        }
    }

    public static void glDisable(int cap) {
        if (realGl() && !deferred()) GL11.glDisable(cap);
        if (live() && (compileList != 0 || !GlState.capIs(cap, false))) {
            if (direct(OP_DISABLE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.disable(cap);
                if (com.rustvulkan.GlStub.on) GL11.glDisable(cap);
            } else {
                emit1(OP_DISABLE, cap);
            }
        }
    }

    public static void glBlendFunc(int src, int dst) {
        if (realGl() && !deferred()) GL11.glBlendFunc(src, dst);
        if (live()) {
            emit4(OP_BLEND_FUNC, src, dst, src, dst);
        }
    }

    public static void glBlendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        if (realGl() && !deferred()) GL14.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
        if (live()) {
            emit4(OP_BLEND_FUNC, srcRgb, dstRgb, srcAlpha, dstAlpha);
        }
    }

    public static void glBlendFuncSeparateEXT(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        if (realGl() && !deferred()) EXTBlendFuncSeparate.glBlendFuncSeparateEXT(srcRgb, dstRgb, srcAlpha, dstAlpha);
        if (live()) {
            emit4(OP_BLEND_FUNC, srcRgb, dstRgb, srcAlpha, dstAlpha);
        }
    }

    public static void glBlendEquation(int mode) {
        if (realGl() && !deferred()) GL14.glBlendEquation(mode);
        if (live()) {
            emit2(OP_BLEND_EQUATION, mode, mode);
        }
    }

    public static void glBlendEquationSeparate(int rgb, int alpha) {
        if (realGl() && !deferred()) GL20.glBlendEquationSeparate(rgb, alpha);
        if (live()) {
            emit2(OP_BLEND_EQUATION, rgb, alpha);
        }
    }

    public static void glBlendColor(float r, float g, float b, float a) {
        if (realGl() && !deferred()) GL14.glBlendColor(r, g, b, a);
        if (live()) {
            emit4(OP_BLEND_COLOR, Float.floatToRawIntBits(r), Float.floatToRawIntBits(g),
                    Float.floatToRawIntBits(b), Float.floatToRawIntBits(a));
        }
    }

    public static void glLogicOp(int op) {
        if (realGl() && !deferred()) GL11.glLogicOp(op);
        if (live()) {
            emit1(OP_LOGIC_OP, op);
        }
    }

    public static void glDepthFunc(int func) {
        if (realGl() && !deferred()) GL11.glDepthFunc(func);
        if (live()) {
            emit1(OP_DEPTH_FUNC, func);
        }
    }

    public static void glDepthMask(boolean write) {
        if (realGl() && !deferred()) GL11.glDepthMask(write);
        if (live() && (compileList != 0 || !GlState.depthWriteIs(write))) {
            if (direct(OP_DEPTH_MASK)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.depthMask(write);
                if (com.rustvulkan.GlStub.on) GL11.glDepthMask(write);
            } else {
                emit1(OP_DEPTH_MASK, write ? 1 : 0);
            }
        }
    }

    public static void glAlphaFunc(int func, float ref) {
        if (realGl() && !deferred()) GL11.glAlphaFunc(func, ref);
        if (live()) {
            emit2(OP_ALPHA_FUNC, func, Float.floatToRawIntBits(ref));
        }
    }

    public static void glCullFace(int mode) {
        if (realGl() && !deferred()) GL11.glCullFace(mode);
        if (live()) {
            emit1(OP_CULL_FACE, mode);
        }
    }

    public static void glFrontFace(int mode) {
        if (realGl() && !deferred()) GL11.glFrontFace(mode);
        if (live()) {
            emit1(OP_FRONT_FACE, mode);
        }
    }

    public static void glColorMask(boolean r, boolean g, boolean b, boolean a) {
        if (realGl() && !deferred()) GL11.glColorMask(r, g, b, a);
        if (live()) {
            emit4(OP_COLOR_MASK, r ? 1 : 0, g ? 1 : 0, b ? 1 : 0, a ? 1 : 0);
        }
    }

    public static void glPolygonOffset(float factor, float units) {
        if (realGl() && !deferred()) GL11.glPolygonOffset(factor, units);
        if (live()) {
            emit2(OP_POLYGON_OFFSET, Float.floatToRawIntBits(factor), Float.floatToRawIntBits(units));
        }
    }

    // ----- matrices ----------------------------------------------------------------------

    /** Matrix stack ops stay unconditional like attrib save/restore: a suppressed
     * push whose pop later runs real (a scope or offscreen transition flipped
     * {@link #elide} mid pair) underflows the driver stack, and the hidden
     * framebuffer's stack must track vanilla's pairs exactly. Content writes
     * (translate/rotate/ortho/...) stay elidable — they don't touch the stacks. */
    public static void glMatrixMode(int mode) {
        if (!deferred()) GL11.glMatrixMode(mode);
        if (execNow()) {
            realMode = mode;
        }
        if (live()) {
            emit1(MOP_MATRIX_MODE, mode);
        }
    }

    public static void glLoadIdentity() {
        if (realGl() && !deferred()) GL11.glLoadIdentity();
        if (live()) {
            emit0(MOP_LOAD_IDENTITY);
        }
    }

    /** LWJGL2 spell — the compat layer merges it into GL11 at runtime; forwards to
     * the f-variant this LWJGL exposes at compile time. */
    public static void glLoadMatrix(FloatBuffer m) {
        if (realGl() && !deferred()) GL11.glLoadMatrixf(m);
        if (live()) {
            emit16(MOP_LOAD_MATRIX, m);
        }
    }

    public static void glLoadMatrixf(FloatBuffer m) {
        if (realGl() && !deferred()) GL11.glLoadMatrixf(m);
        if (live()) {
            emit16(MOP_LOAD_MATRIX, m);
        }
    }

    public static void glMultMatrix(FloatBuffer m) {
        if (realGl() && !deferred()) GL11.glMultMatrixf(m);
        if (live()) {
            emit16(MOP_MULT_MATRIX, m);
        }
    }

    public static void glMultMatrixf(FloatBuffer m) {
        if (realGl() && !deferred()) GL11.glMultMatrixf(m);
        if (live()) {
            emit16(MOP_MULT_MATRIX, m);
        }
    }

    public static void glPushMatrix() {
        if (!deferred()) GL11.glPushMatrix();
        if (execNow()) {
            int slot = stackSlot(realMode);
            if (slot >= 0) {
                realDepth[slot]++;
            }
        }
        if (live()) {
            if (direct(MOP_PUSH_MATRIX)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.pushMatrix();
                if (com.rustvulkan.GlStub.on) GL11.glPushMatrix();
            } else {
                emit0(MOP_PUSH_MATRIX);
            }
        }
    }

    public static void glPopMatrix() {
        int slot = stackSlot(realMode);
        // GL-less: the stub flags underflows itself (and feeds GlState), so the
        // real-driver guard is off — the deferred pop runs like the mirror's.
        if (!com.rustvulkan.GlStub.on && execNow() && slot >= 0 && realDepth[slot] <= 0) {
            underflowSkip("matrix pop");
        } else {
            if (!deferred()) GL11.glPopMatrix();
            if (execNow() && slot >= 0) {
                realDepth[slot]--;
            }
        }
        if (live()) {
            if (direct(MOP_POP_MATRIX)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.popMatrix();
                if (com.rustvulkan.GlStub.on) GL11.glPopMatrix();
            } else {
                emit0(MOP_POP_MATRIX);
            }
        }
    }

    public static void glTranslatef(float x, float y, float z) {
        if (realGl() && !deferred()) GL11.glTranslatef(x, y, z);
        if (live()) {
            if (direct(MOP_TRANSLATE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.translate(x, y, z);
                if (com.rustvulkan.GlStub.on) GL11.glTranslatef(x, y, z);
            } else {
                emit4(MOP_TRANSLATE, Float.floatToRawIntBits(x), Float.floatToRawIntBits(y),
                        Float.floatToRawIntBits(z), 0);
            }
        }
    }

    public static void glTranslated(double x, double y, double z) {
        if (realGl() && !deferred()) GL11.glTranslated(x, y, z);
        if (live()) {
            if (direct(MOP_TRANSLATE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.translate((float) x, (float) y, (float) z);
                if (com.rustvulkan.GlStub.on) GL11.glTranslatef((float) x, (float) y, (float) z);
            } else {
                emit4(MOP_TRANSLATE, Float.floatToRawIntBits((float) x), Float.floatToRawIntBits((float) y),
                        Float.floatToRawIntBits((float) z), 0);
            }
        }
    }

    public static void glRotatef(float angle, float x, float y, float z) {
        if (realGl() && !deferred()) GL11.glRotatef(angle, x, y, z);
        if (live()) {
            if (direct(MOP_ROTATE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.rotate(angle, x, y, z);
                if (com.rustvulkan.GlStub.on) GL11.glRotatef(angle, x, y, z);
            } else {
                emit4(MOP_ROTATE, Float.floatToRawIntBits(angle), Float.floatToRawIntBits(x),
                        Float.floatToRawIntBits(y), Float.floatToRawIntBits(z));
            }
        }
    }

    public static void glRotated(double angle, double x, double y, double z) {
        if (realGl() && !deferred()) GL11.glRotated(angle, x, y, z);
        if (live()) {
            if (direct(MOP_ROTATE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.rotate((float) angle, (float) x, (float) y, (float) z);
                if (com.rustvulkan.GlStub.on) GL11.glRotatef((float) angle, (float) x, (float) y, (float) z);
            } else {
                emit4(MOP_ROTATE, Float.floatToRawIntBits((float) angle), Float.floatToRawIntBits((float) x),
                        Float.floatToRawIntBits((float) y), Float.floatToRawIntBits((float) z));
            }
        }
    }

    public static void glScalef(float x, float y, float z) {
        if (realGl() && !deferred()) GL11.glScalef(x, y, z);
        if (live()) {
            if (direct(MOP_SCALE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.scale(x, y, z);
                if (com.rustvulkan.GlStub.on) GL11.glScalef(x, y, z);
            } else {
                emit4(MOP_SCALE, Float.floatToRawIntBits(x), Float.floatToRawIntBits(y),
                        Float.floatToRawIntBits(z), 0);
            }
        }
    }

    public static void glScaled(double x, double y, double z) {
        if (realGl() && !deferred()) GL11.glScaled(x, y, z);
        if (live()) {
            if (direct(MOP_SCALE)) {
                if (!com.rustvulkan.GlStub.on) GlMirror.scale((float) x, (float) y, (float) z);
                if (com.rustvulkan.GlStub.on) GL11.glScalef((float) x, (float) y, (float) z);
            } else {
                emit4(MOP_SCALE, Float.floatToRawIntBits((float) x), Float.floatToRawIntBits((float) y),
                        Float.floatToRawIntBits((float) z), 0);
            }
        }
    }

    public static void glOrtho(double l, double r, double b, double t, double n, double f) {
        if (realGl() && !deferred()) GL11.glOrtho(l, r, b, t, n, f);
        if (live()) {
            emit6(MOP_ORTHO, Float.floatToRawIntBits((float) l), Float.floatToRawIntBits((float) r),
                    Float.floatToRawIntBits((float) b), Float.floatToRawIntBits((float) t),
                    Float.floatToRawIntBits((float) n), Float.floatToRawIntBits((float) f));
        }
    }

    public static void glFrustum(double l, double r, double b, double t, double n, double f) {
        if (realGl() && !deferred()) GL11.glFrustum(l, r, b, t, n, f);
        if (live()) {
            emit6(MOP_FRUSTUM, Float.floatToRawIntBits((float) l), Float.floatToRawIntBits((float) r),
                    Float.floatToRawIntBits((float) b), Float.floatToRawIntBits((float) t),
                    Float.floatToRawIntBits((float) n), Float.floatToRawIntBits((float) f));
        }
    }

    public static void gluPerspective(float fovy, float aspect, float zNear, float zFar) {
        if (!deferred()) Project.gluPerspective(fovy, aspect, zNear, zFar);
        if (live()) {
            emit4(MOP_GLU_PERSPECTIVE, Float.floatToRawIntBits(fovy), Float.floatToRawIntBits(aspect),
                    Float.floatToRawIntBits(zNear), Float.floatToRawIntBits(zFar));
        }
    }

    // ----- texture units -------------------------------------------------------------------

    public static void glActiveTexture(int unit) {
        if (!deferred()) GL13.glActiveTexture(unit);
        if (live()) {
            emit1(MOP_ACTIVE_TEXTURE, unit);
        }
    }

    public static void glActiveTextureARB(int unit) {
        if (!deferred()) ARBMultitexture.glActiveTextureARB(unit);
        if (live()) {
            emit1(MOP_ACTIVE_TEXTURE, unit);
        }
    }

    public static void glBindTexture(int target, int id) {
        if (!deferred()) GL11.glBindTexture(target, id);
        if (live()) {
            emit2(MOP_BIND_TEXTURE, target, id);
        }
    }

    public static void glTexCoord2f(float s, float t) {
        if (realGl() && !deferred()) GL11.glTexCoord2f(s, t);
        com.rustvulkan.GuiCapture.imTexCoord(s, t);
        if (live()) {
            emit4(MOP_TEX_COORD, Float.floatToRawIntBits(s), Float.floatToRawIntBits(t), 0,
                    Float.floatToRawIntBits(1f));
        }
    }

    public static void glMultiTexCoord2f(int unit, float s, float t) {
        if (realGl() && !deferred()) GL13.glMultiTexCoord2f(unit, s, t);
        if (live()) {
            emit4(MOP_MULTI_TEX_COORD, unit, Float.floatToRawIntBits(s), Float.floatToRawIntBits(t), 0);
        }
    }

    public static void glMultiTexCoord2fARB(int unit, float s, float t) {
        if (realGl() && !deferred()) ARBMultitexture.glMultiTexCoord2fARB(unit, s, t);
        if (live()) {
            emit4(MOP_MULTI_TEX_COORD, unit, Float.floatToRawIntBits(s), Float.floatToRawIntBits(t), 0);
        }
    }

    /** Mirror-only emit for {@code GlProxy} spellings that forward to GL themselves —
     * every intercepted setter must reach the mirror or the records go stale. */
    public static void emitTexCoord(float s, float t, float r, float q) {
        if (live()) {
            emit4(MOP_TEX_COORD, Float.floatToRawIntBits(s), Float.floatToRawIntBits(t),
                    Float.floatToRawIntBits(r), Float.floatToRawIntBits(q));
        }
    }

    public static void glNormal3f(float x, float y, float z) {
        if (realGl()) GL11.glNormal3f(x, y, z);
        com.rustvulkan.GuiCapture.imNormal(x, y, z);
    }

    // ----- scissor / viewport / depth range / shade model / stencil -------------------------

    public static void glScissor(int x, int y, int w, int h) {
        if (realGl() && !deferred()) GL11.glScissor(x, y, w, h);
        if (live()) {
            emit4(MOP_SCISSOR, x, y, w, h);
        }
    }

    public static void glViewport(int x, int y, int w, int h) {
        if (!deferred()) GL11.glViewport(x, y, w, h);
        com.rustvulkan.GuiCapture.viewport(x, y, w, h);
        if (live()) {
            emit4(MOP_VIEWPORT, x, y, w, h);
        }
    }

    public static void glDepthRange(double near, double far) {
        if (realGl() && !deferred()) GL11.glDepthRange(near, far);
        if (live()) {
            emit2(MOP_DEPTH_RANGE, Float.floatToRawIntBits((float) near), Float.floatToRawIntBits((float) far));
        }
    }

    public static void glDepthRangef(float near, float far) {
        if (!deferred()) org.lwjgl.opengl.GL41.glDepthRangef(near, far);
        if (live()) {
            emit2(MOP_DEPTH_RANGE, Float.floatToRawIntBits(near), Float.floatToRawIntBits(far));
        }
    }

    public static void glShadeModel(int mode) {
        if (realGl() && !deferred()) GL11.glShadeModel(mode);
        if (live()) {
            emit1(MOP_SHADE_MODEL, mode);
        }
    }

    public static void glStencilFunc(int func, int ref, int mask) {
        if (realGl() && !deferred()) GL11.glStencilFunc(func, ref, mask);
        if (live()) {
            emit4(MOP_STENCIL_FUNC, func, ref, mask, 0);
        }
    }

    public static void glStencilOp(int fail, int zfail, int zpass) {
        if (realGl() && !deferred()) GL11.glStencilOp(fail, zfail, zpass);
        if (live()) {
            emit4(MOP_STENCIL_OP, fail, zfail, zpass, 0);
        }
    }

    public static void glStencilMask(int mask) {
        if (realGl() && !deferred()) GL11.glStencilMask(mask);
        if (live()) {
            emit1(MOP_STENCIL_MASK, mask);
        }
    }

    public static void glStencilFuncSeparate(int face, int func, int ref, int mask) {
        if (realGl() && !deferred()) GL20.glStencilFuncSeparate(face, func, ref, mask);
        if (live()) {
            emit4(MOP_STENCIL_FUNC_SEP, face, func, ref, mask);
        }
    }

    public static void glStencilOpSeparate(int face, int fail, int zfail, int zpass) {
        if (realGl() && !deferred()) GL20.glStencilOpSeparate(face, fail, zfail, zpass);
        if (live()) {
            emit4(MOP_STENCIL_OP_SEP, face, fail, zfail, zpass);
        }
    }

    public static void glStencilMaskSeparate(int face, int mask) {
        if (realGl() && !deferred()) GL20.glStencilMaskSeparate(face, mask);
        if (live()) {
            emit2(MOP_STENCIL_MASK_SEP, face, mask);
        }
    }

    // ----- tex env / lights -------------------------------------------------------------------

    public static void glTexEnvi(int target, int pname, int value) {
        if (realGl() && !deferred()) GL11.glTexEnvi(target, pname, value);
        if (live()) {
            emit4(MOP_TEXENV_I, target, pname, value, 0);
        }
    }

    public static void glTexEnvf(int target, int pname, float value) {
        if (realGl() && !deferred()) GL11.glTexEnvf(target, pname, value);
        if (live()) {
            emit4(MOP_TEXENV_I, target, pname, Float.floatToRawIntBits(value), 0);
        }
    }

    /** Vector form used by {@code GlStateManager.setTexEnv}: env colour. */
    public static void glTexEnv(int target, int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glTexEnvfv(target, pname, value);
        if (live()) {
            OUT[2] = target;
            OUT[3] = pname;
            for (int i = 0; i < 4 && i < value.remaining(); i++) {
                OUT[4 + i] = Float.floatToRawIntBits(value.get(value.position() + i));
            }
            emit(MOP_TEXENV_FV, 6);
        }
    }

    public static void glTexEnvfv(int target, int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glTexEnvfv(target, pname, value);
        if (live()) {
            OUT[2] = target;
            OUT[3] = pname;
            for (int i = 0; i < 4 && i < value.remaining(); i++) {
                OUT[4 + i] = Float.floatToRawIntBits(value.get(value.position() + i));
            }
            emit(MOP_TEXENV_FV, 6);
        }
    }

    public static void glLight(int light, int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glLightfv(light, pname, value);
        if (live()) {
            emitLight(MOP_LIGHT, light, pname, value);
        }
    }

    public static void glLightfv(int light, int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glLightfv(light, pname, value);
        if (live()) {
            emitLight(MOP_LIGHT, light, pname, value);
        }
    }

    public static void glLightModel(int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glLightModelfv(pname, value);
        if (live()) {
            emitLight(MOP_LIGHT_MODEL, 0, pname, value);
        }
    }

    public static void glLightModelfv(int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glLightModelfv(pname, value);
        if (live()) {
            emitLight(MOP_LIGHT_MODEL, 0, pname, value);
        }
    }

    public static void glMaterial(int face, int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glMaterialfv(face, pname, value);
        if (live()) {
            emitLight(MOP_MATERIAL, face, pname, value);
        }
    }

    public static void glMaterialfv(int face, int pname, FloatBuffer value) {
        if (realGl() && !deferred()) GL11.glMaterialfv(face, pname, value);
        if (live()) {
            emitLight(MOP_MATERIAL, face, pname, value);
        }
    }

    private static void emitLight(int op, int first, int pname, FloatBuffer v) {
        OUT[2] = first;
        OUT[3] = pname;
        for (int i = 0; i < 4 && i < v.remaining(); i++) {
            OUT[4 + i] = Float.floatToRawIntBits(v.get(v.position() + i));
        }
        emit(op, 6);
    }

    // ----- programs, attrib stacks, display lists ----------------------------------------------

    public static void glUseProgram(int program) {
        if (realGl() && !deferred()) GL20.glUseProgram(program);
        if (live()) {
            emit1(MOP_USE_PROGRAM, program);
        }
    }

    public static void glUseProgramObjectARB(int program) {
        if (!deferred()) org.lwjgl.opengl.ARBShaderObjects.glUseProgramObjectARB(program);
        if (live()) {
            emit1(MOP_USE_PROGRAM, program);
        }
    }

    // ----- framebuffer objects ---------------------------------------------------
    // EXT/ARB spellings reach these wrappers too (the table strips the suffix);
    // GL30 carries the same semantics on every driver 1.12 runs on. Resource
    // calls forward unconditionally — elision only skips draw-state writes, and
    // real offscreen passes still need their targets.

    public static void glBindFramebuffer(int target, int fbo) {
        GL30.glBindFramebuffer(target, fbo);
        if (live()) {
            GlObjects.bindFramebuffer(target, fbo);
            GuiCapture.rawFboTarget(GlState.drawFramebuffer());
        }
    }

    public static int glGenFramebuffers() {
        return GL30.glGenFramebuffers();
    }

    public static void glGenFramebuffers(java.nio.IntBuffer ids) {
        GL30.glGenFramebuffers(ids);
    }

    public static void glDeleteFramebuffers(int id) {
        GL30.glDeleteFramebuffers(id);
        if (live()) {
            GlObjects.deleteFramebuffer(id);
            GuiCapture.fboDeleted(id);
            // A bound FBO's deletion rebinds 0 — refresh the lane/offscreen state.
            GuiCapture.rawFboTarget(GlState.drawFramebuffer());
        }
    }

    public static void glDeleteFramebuffers(java.nio.IntBuffer ids) {
        GL30.glDeleteFramebuffers(ids);
        if (live()) {
            for (int i = ids.position(); i < ids.limit(); i++) {
                int id = ids.get(i);
                GlObjects.deleteFramebuffer(id);
                GuiCapture.fboDeleted(id);
            }
            GuiCapture.rawFboTarget(GlState.drawFramebuffer());
        }
    }

    public static int glCheckFramebufferStatus(int target) {
        return GL30.glCheckFramebufferStatus(target);
    }

    public static void glFramebufferTexture2D(int target, int attachment, int texTarget, int tex,
            int level) {
        GL30.glFramebufferTexture2D(target, attachment, texTarget, tex, level);
        if (live()) {
            // Only 2D colour attachments can host the GPU lane — cube faces and
            // 3D slices stay on the readback floor.
            GlObjects.framebufferTexture(target, attachment,
                    texTarget == GL11.GL_TEXTURE_2D ? tex : 0);
        }
    }

    public static void glFramebufferTexture1D(int target, int attachment, int texTarget, int tex,
            int level) {
        GL30.glFramebufferTexture1D(target, attachment, texTarget, tex, level);
        if (live()) {
            GlObjects.framebufferTexture(target, attachment, 0);
        }
    }

    public static void glFramebufferTexture3D(int target, int attachment, int texTarget, int tex,
            int level, int zoffset) {
        GL30.glFramebufferTexture3D(target, attachment, texTarget, tex, level, zoffset);
        if (live()) {
            GlObjects.framebufferTexture(target, attachment, 0);
        }
    }

    public static void glFramebufferRenderbuffer(int target, int attachment, int rbTarget, int rb) {
        GL30.glFramebufferRenderbuffer(target, attachment, rbTarget, rb);
        if (live()) {
            GlObjects.framebufferRenderbuffer(target, attachment);
        }
    }

    public static void glBindRenderbuffer(int target, int rb) {
        GL30.glBindRenderbuffer(target, rb);
    }

    public static int glGenRenderbuffers() {
        return GL30.glGenRenderbuffers();
    }

    public static void glGenRenderbuffers(java.nio.IntBuffer ids) {
        GL30.glGenRenderbuffers(ids);
    }

    public static void glDeleteRenderbuffers(int id) {
        GL30.glDeleteRenderbuffers(id);
    }

    public static void glDeleteRenderbuffers(java.nio.IntBuffer ids) {
        GL30.glDeleteRenderbuffers(ids);
    }

    public static void glRenderbufferStorage(int target, int format, int width, int height) {
        GL30.glRenderbufferStorage(target, format, width, height);
    }

    public static void glRenderbufferStorageMultisample(int target, int samples, int format,
            int width, int height) {
        GL30.glRenderbufferStorageMultisample(target, samples, format, width, height);
    }

    public static void glGenerateMipmap(int target) {
        GL30.glGenerateMipmap(target);
        if (live()) {
            com.rustvulkan.EntityTextures.changed(target, 0);
        }
    }

    public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0,
            int dstY0, int dstX1, int dstY1, int mask, int filter) {
        GL30.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
        // The dst attachment's contents changed without a texture write: the
        // readback floor refreshes it on next bind.
    }

    public static boolean glIsFramebuffer(int id) {
        return GL30.glIsFramebuffer(id);
    }

    public static boolean glIsRenderbuffer(int id) {
        return GL30.glIsRenderbuffer(id);
    }

    // ----- vertex-buffer objects ---------------------------------------------------
    // GL15 core + ARB-suffixed spellings share these wrappers. Contents are
    // mirrored so VBO draws can expand into the same dynamic-mesh lane as
    // client-array draws (GlProxy.drawRange).

    public static int glGenBuffers() {
        return GL15.glGenBuffers();
    }

    public static void glGenBuffers(java.nio.IntBuffer ids) {
        GL15.glGenBuffers(ids);
    }

    public static void glBindBuffer(int target, int id) {
        GL15.glBindBuffer(target, id);
        if (live()) {
            GlObjects.bindBuffer(target, id);
        }
    }

    public static void glDeleteBuffers(int id) {
        GL15.glDeleteBuffers(id);
        if (live()) {
            GlObjects.deleteBuffer(id);
        }
    }

    public static void glDeleteBuffers(java.nio.IntBuffer ids) {
        GL15.glDeleteBuffers(ids);
        if (live()) {
            for (int i = ids.position(); i < ids.limit(); i++) {
                GlObjects.deleteBuffer(ids.get(i));
            }
        }
    }

    public static boolean glIsBuffer(int id) {
        return GL15.glIsBuffer(id);
    }

    /** Copies {@code data}'s remaining elements into a native-order byte[].
     * Uploads past {@code SNAPSHOT_MAX} return null — the mirror marks the
     * buffer unknown and its draws keep the readback floor instead of
     * ballooning memory (vanilla terrain VBOs never reach a captured draw
     * site, so nothing is lost). */
    private static final int SNAPSHOT_MAX = 4 << 20;

    private static byte[] snapshot(java.nio.Buffer data, int elem) {
        if (data == null) {
            return null;
        }
        int n = data.remaining();
        if ((long) n * elem > SNAPSHOT_MAX) {
            return null;
        }
        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(n * elem)
                .order(java.nio.ByteOrder.nativeOrder());
        if (data instanceof java.nio.ByteBuffer b) {
            out.put(b.duplicate());
        } else if (data instanceof java.nio.FloatBuffer f) {
            java.nio.FloatBuffer d = f.duplicate();
            while (d.hasRemaining()) out.putFloat(d.get());
        } else if (data instanceof java.nio.IntBuffer ib) {
            java.nio.IntBuffer d = ib.duplicate();
            while (d.hasRemaining()) out.putInt(d.get());
        } else if (data instanceof java.nio.ShortBuffer s) {
            java.nio.ShortBuffer d = s.duplicate();
            while (d.hasRemaining()) out.putShort(d.get());
        } else if (data instanceof java.nio.DoubleBuffer db) {
            java.nio.DoubleBuffer d = db.duplicate();
            while (d.hasRemaining()) out.putDouble(d.get());
        }
        return out.array();
    }

    public static void glBufferData(int target, long size, int usage) {
        GL15.glBufferData(target, size, usage);
        if (live()) {
            GlObjects.bufferData(target, null);
        }
    }

    public static void glBufferData(int target, java.nio.ByteBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
        if (live()) {
            GlObjects.bufferData(target, snapshot(data, 1));
        }
    }

    public static void glBufferData(int target, java.nio.FloatBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
        if (live()) {
            GlObjects.bufferData(target, snapshot(data, 4));
        }
    }

    public static void glBufferData(int target, java.nio.IntBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
        if (live()) {
            GlObjects.bufferData(target, snapshot(data, 4));
        }
    }

    public static void glBufferData(int target, java.nio.ShortBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
        if (live()) {
            GlObjects.bufferData(target, snapshot(data, 2));
        }
    }

    public static void glBufferData(int target, java.nio.DoubleBuffer data, int usage) {
        GL15.glBufferData(target, data, usage);
        if (live()) {
            GlObjects.bufferData(target, snapshot(data, 8));
        }
    }

    public static void glBufferSubData(int target, long offset, java.nio.ByteBuffer data) {
        GL15.glBufferSubData(target, offset, data);
        if (live()) {
            GlObjects.bufferSubData(target, offset, snapshot(data, 1));
        }
    }

    public static void glBufferSubData(int target, long offset, java.nio.FloatBuffer data) {
        GL15.glBufferSubData(target, offset, data);
        if (live()) {
            GlObjects.bufferSubData(target, offset, snapshot(data, 4));
        }
    }

    public static void glBufferSubData(int target, long offset, java.nio.IntBuffer data) {
        GL15.glBufferSubData(target, offset, data);
        if (live()) {
            GlObjects.bufferSubData(target, offset, snapshot(data, 4));
        }
    }

    public static void glBufferSubData(int target, long offset, java.nio.ShortBuffer data) {
        GL15.glBufferSubData(target, offset, data);
        if (live()) {
            GlObjects.bufferSubData(target, offset, snapshot(data, 2));
        }
    }

    public static void glBufferSubData(int target, long offset, java.nio.DoubleBuffer data) {
        GL15.glBufferSubData(target, offset, data);
        if (live()) {
            GlObjects.bufferSubData(target, offset, snapshot(data, 8));
        }
    }

    public static java.nio.ByteBuffer glMapBuffer(int target, int access) {
        java.nio.ByteBuffer mapped = GL15.glMapBuffer(target, access);
        if (live()) {
            GlObjects.mapBuffer(target, 0, mapped);
        }
        return mapped;
    }

    public static java.nio.ByteBuffer glMapBuffer(int target, int access,
            java.nio.ByteBuffer oldBuffer) {
        java.nio.ByteBuffer mapped = GL15.glMapBuffer(target, access, oldBuffer);
        if (live()) {
            GlObjects.mapBuffer(target, 0, mapped);
        }
        return mapped;
    }

    public static java.nio.ByteBuffer glMapBufferRange(int target, long offset, long length,
            int access) {
        java.nio.ByteBuffer mapped = GL30.glMapBufferRange(target, offset, length, access);
        if (live()) {
            GlObjects.mapBuffer(target, offset, mapped);
        }
        return mapped;
    }

    public static void glFlushMappedBufferRange(int target, long offset, long length) {
        GL30.glFlushMappedBufferRange(target, offset, length);
        // The unmap copy already folds the whole mapped range into the mirror.
    }

    public static boolean glUnmapBuffer(int target) {
        if (live()) {
            GlObjects.unmapBuffer();
        }
        return GL15.glUnmapBuffer(target);
    }

    /** Real call stays unconditional (readback/offscreen lanes still consume driver
     * state); the mirror snapshots itself instead of resyncing — resync stops for
     * good once suppression elides, which left popped groups un-restored. */
    public static void glPushAttrib(int mask) {
        if (!deferred()) GL11.glPushAttrib(mask);
        if (execNow()) {
            realAttribDepth++;
        }
        if (live()) {
            emit1(MOP_PUSH_ATTRIB, mask);
        }
    }

    public static void glPopAttrib() {
        // GL-less: the stub tracks its own attrib stack and reports underflow —
        // the guard only protects real drivers.
        if (!com.rustvulkan.GlStub.on && execNow() && realAttribDepth <= 0) {
            underflowSkip("attrib pop");
        } else {
            if (!deferred()) GL11.glPopAttrib();
            if (execNow()) {
                realAttribDepth--;
                if (!deferred()) {
                    // GL_TRANSFORM_BIT restores the pushed matrix mode — re-read it.
                    realMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
                }
            }
        }
        if (live()) {
            emit0(MOP_POP_ATTRIB);
        }
        if (execNow() && com.rustvulkan.GlStub.on) {
            // The deferred pop just restored the pushed mode on the stub.
            realMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        }
    }

    public static void glNewList(int list, int mode) {
        GL11.glNewList(list, mode);
        if (live()) {
            compileList = list;
            compileExec = mode == GL11.GL_COMPILE_AND_EXECUTE;
            listLen = 0;
        }
    }

    public static void glEndList() {
        GL11.glEndList();
        if (live() && compileList != 0) {
            LIST_OPS.put(compileList, Arrays.copyOf(listBuf, listLen));
            compileList = 0;
            compileExec = false;
        }
    }

    /** Mod call sites of {@code glCallList}: replay the recorded ops unless the capture
     * path already did ({@link #replayList} marks {@link #skipReplay}). */
    public static void glCallList(int list) {
        if (live() && list != skipReplay) {
            replayList(list);
        }
        skipReplay = -1;
        // A masked scope discards the replay's framebuffer writes anyway —
        // skipping the submission is the win; mirror replay above still runs.
        if (!GuiCapture.dropping()) {
            GL11.glCallList(list);
        }
    }

    public static void glCallLists(IntBuffer lists) {
        if (live()) {
            for (int i = 0; i < lists.remaining(); i++) {
                replayList(lists.get(lists.position() + i));
            }
            skipReplay = -1;
        }
        if (!GuiCapture.dropping()) {
            GL11.glCallLists(lists);
        }
    }

    public static void glDeleteLists(int list, int range) {
        GL11.glDeleteLists(list, range);
        if (live()) {
            for (int i = list; i < list + range; i++) {
                LIST_OPS.remove(i);
            }
        }
    }

    // ----- queries ---------------------------------------------------------------------
    // Mirror-first for pnames it tracks: under suppression the driver is deliberately
    // stale, so the logical state is the only correct answer anyway. Everything else
    // falls through to the real driver unchanged — including pixel readbacks, object
    // status, error and limits queries the mirror can never know.

    public static int glGetInteger(int pname) {
        if (live()) {
            Integer v = !com.rustvulkan.GlStub.on ? GlMirror.queryInteger(pname) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glGetInteger(pname);
    }

    public static void glGetIntegerv(int pname, IntBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryIntegerv(pname, out)) {
            return;
        }
        GL11.glGetIntegerv(pname, out);
    }

    public static void glGetInteger(int pname, IntBuffer out) {
        glGetIntegerv(pname, out);
    }

    public static float glGetFloat(int pname) {
        if (live()) {
            Float v = !com.rustvulkan.GlStub.on ? GlMirror.queryFloat(pname) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glGetFloat(pname);
    }

    public static void glGetFloatv(int pname, FloatBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryFloatv(pname, out)) {
            return;
        }
        GL11.glGetFloatv(pname, out);
    }

    public static void glGetFloat(int pname, FloatBuffer out) {
        glGetFloatv(pname, out);
    }

    public static double glGetDouble(int pname) {
        if (live()) {
            Float v = !com.rustvulkan.GlStub.on ? GlMirror.queryFloat(pname) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glGetDouble(pname);
    }

    public static void glGetDoublev(int pname, DoubleBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryDoublev(pname, out)) {
            return;
        }
        GL11.glGetDoublev(pname, out);
    }

    public static void glGetDouble(int pname, DoubleBuffer out) {
        glGetDoublev(pname, out);
    }

    public static boolean glGetBoolean(int pname) {
        if (live()) {
            Boolean v = !com.rustvulkan.GlStub.on ? GlMirror.queryBoolean(pname) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glGetBoolean(pname);
    }

    public static void glGetBooleanv(int pname, ByteBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryBooleanv(pname, out)) {
            return;
        }
        GL11.glGetBooleanv(pname, out);
    }

    public static void glGetBoolean(int pname, ByteBuffer out) {
        glGetBooleanv(pname, out);
    }

    public static boolean glIsEnabled(int cap) {
        if (live()) {
            Boolean v = !com.rustvulkan.GlStub.on ? GlMirror.queryEnabled(cap) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glIsEnabled(cap);
    }

    public static int glGetTexEnvi(int target, int pname) {
        if (live()) {
            Integer v = !com.rustvulkan.GlStub.on ? GlMirror.queryTexEnvi(target, pname) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glGetTexEnvi(target, pname);
    }

    public static float glGetTexEnvf(int target, int pname) {
        if (live()) {
            Float v = !com.rustvulkan.GlStub.on ? GlMirror.queryTexEnvf(target, pname) : null;
            if (v != null) {
                return v;
            }
        }
        return GL11.glGetTexEnvf(target, pname);
    }

    public static void glGetTexEnvfv(int target, int pname, FloatBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryTexEnvfv(target, pname, out)) {
            return;
        }
        GL11.glGetTexEnvfv(target, pname, out);
    }

    public static void glGetTexEnv(int target, int pname, FloatBuffer out) {
        glGetTexEnvfv(target, pname, out);
    }

    public static void glGetTexEnviv(int target, int pname, IntBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryTexEnviv(target, pname, out)) {
            return;
        }
        GL11.glGetTexEnviv(target, pname, out);
    }

    public static void glGetTexEnv(int target, int pname, IntBuffer out) {
        glGetTexEnviv(target, pname, out);
    }

    public static void glGetLightfv(int light, int pname, FloatBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryLightfv(light, pname, out)) {
            return;
        }
        GL11.glGetLightfv(light, pname, out);
    }

    public static void glGetLight(int light, int pname, FloatBuffer out) {
        glGetLightfv(light, pname, out);
    }

    public static void glGetMaterialfv(int face, int pname, FloatBuffer out) {
        if (live() && !com.rustvulkan.GlStub.on && GlMirror.queryMaterialfv(face, pname, out)) {
            return;
        }
        GL11.glGetMaterialfv(face, pname, out);
    }

    public static void glGetMaterial(int face, int pname, FloatBuffer out) {
        glGetMaterialfv(face, pname, out);
    }

    // ----- gated submissions + untracked elidable state --------------------------------
    // Draw submissions and draw-only state the mirror doesn't track: under suppression
    // they would only write the masked hidden framebuffer, so elide skips them entirely.
    // {@link #realBegin} pairs begin/end so a dropped begin never leaves a real glEnd
    // behind (GL_INVALID_OPERATION); state ops inside a dropped begin are skipped by
    // the same elide flag that gated it, keeping the sequence consistent.

    /** A real {@code glBegin} executed on the owner context; its {@code glEnd} must run. */
    private static boolean realBegin;

    public static void glBegin(int mode) {
        if (realGl()) {
            GL11.glBegin(mode);
            if (live()) {
                realBegin = true;
            }
        } else {
            realBegin = false;
        }
    }

    public static void glEnd() {
        if (live()) {
            if (!realBegin) {
                return;
            }
            realBegin = false;
        }
        GL11.glEnd();
    }

    public static void glClear(int mask) {
        if (realGl()) {
            GL11.glClear(mask);
        }
    }

    public static void glClearColor(float r, float g, float b, float a) {
        if (realGl()) {
            GL11.glClearColor(r, g, b, a);
        }
    }

    public static void glClearDepth(double d) {
        if (realGl()) {
            GL11.glClearDepth(d);
        }
    }

    public static void glClearStencil(int s) {
        if (realGl()) {
            GL11.glClearStencil(s);
        }
    }

    public static void glClearAccum(float r, float g, float b, float a) {
        if (realGl()) {
            GL11.glClearAccum(r, g, b, a);
        }
    }

    public static void glClearIndex(float c) {
        if (realGl()) {
            GL11.glClearIndex(c);
        }
    }

    public static void glDrawArrays(int mode, int first, int count) {
        if (realGl()) {
            GL11.glDrawArrays(mode, first, count);
        }
    }

    public static void glDrawElements(int mode, ByteBuffer indices) {
        if (realGl()) {
            GL11.glDrawElements(mode, indices);
        }
    }

    public static void glDrawElements(int mode, IntBuffer indices) {
        if (realGl()) {
            GL11.glDrawElements(mode, indices);
        }
    }

    public static void glDrawElements(int mode, java.nio.ShortBuffer indices) {
        if (realGl()) {
            GL11.glDrawElements(mode, indices);
        }
    }

    public static void glDrawElements(int mode, int count, int type, long offset) {
        if (realGl()) {
            GL11.glDrawElements(mode, count, type, offset);
        }
    }

    public static void glDrawElements(int mode, int first, int count, int type) {
        if (realGl()) {
            GL11.glDrawElements(mode, first, count, type);
        }
    }

    public static void glDrawRangeElements(int mode, int start, int end, int count,
            int type, long offset) {
        if (realGl()) {
            GL12.glDrawRangeElements(mode, start, end, count, type, offset);
        }
    }

    public static void glDrawRangeElements(int mode, int start, int end,
            ByteBuffer indices) {
        if (realGl()) {
            GL12.glDrawRangeElements(mode, start, end, indices);
        }
    }

    public static void glDrawRangeElements(int mode, int start, int end,
            IntBuffer indices) {
        if (realGl()) {
            GL12.glDrawRangeElements(mode, start, end, indices);
        }
    }

    public static void glDrawRangeElements(int mode, int start, int end,
            java.nio.ShortBuffer indices) {
        if (realGl()) {
            GL12.glDrawRangeElements(mode, start, end, indices);
        }
    }

    public static void glMultiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (realGl()) {
            GL14.glMultiDrawArrays(mode, firsts, counts);
        }
    }

    public static void glDrawPixels(int w, int h, ByteBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        }
    }

    public static void glDrawPixels(int w, int h, IntBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_INT, pixels);
        }
    }

    public static void glDrawPixels(int w, int h, java.nio.ShortBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, pixels);
        }
    }

    public static void glBitmap(int w, int h, float xbo, float ybo, float xbi, float ybi,
            ByteBuffer bitmap) {
        if (realGl()) {
            GL11.glBitmap(w, h, xbo, ybo, xbi, ybi, bitmap);
        }
    }

    public static void glRectf(float x1, float y1, float x2, float y2) {
        if (realGl()) {
            GL11.glRectf(x1, y1, x2, y2);
        }
    }

    public static void glRectd(double x1, double y1, double x2, double y2) {
        if (realGl()) {
            GL11.glRectd(x1, y1, x2, y2);
        }
    }

    public static void glRecti(int x1, int y1, int x2, int y2) {
        if (realGl()) {
            GL11.glRecti(x1, y1, x2, y2);
        }
    }

    public static void glAccum(int op, float value) {
        if (realGl()) {
            GL11.glAccum(op, value);
        }
    }

    // ----- vertex-family: current-state inside begin (mirror emits live separately) -----

    public static void glVertex2f(float x, float y) {
        if (realGl()) {
            GL11.glVertex2f(x, y);
        }
    }

    public static void glVertex2d(double x, double y) {
        if (realGl()) {
            GL11.glVertex2d(x, y);
        }
    }

    public static void glVertex2i(int x, int y) {
        if (realGl()) {
            GL11.glVertex2i(x, y);
        }
    }

    public static void glVertex3f(float x, float y, float z) {
        if (realGl()) {
            GL11.glVertex3f(x, y, z);
        }
    }

    public static void glVertex3d(double x, double y, double z) {
        if (realGl()) {
            GL11.glVertex3d(x, y, z);
        }
    }

    public static void glVertex3i(int x, int y, int z) {
        if (realGl()) {
            GL11.glVertex3i(x, y, z);
        }
    }

    public static void glVertex4f(float x, float y, float z, float w) {
        if (realGl()) {
            GL11.glVertex4f(x, y, z, w);
        }
    }

    public static void glVertex4d(double x, double y, double z, double w) {
        if (realGl()) {
            GL11.glVertex4d(x, y, z, w);
        }
    }

    public static void glVertex4i(int x, int y, int z, int w) {
        if (realGl()) {
            GL11.glVertex4i(x, y, z, w);
        }
    }

    public static void glColor3f(float r, float g, float b) {
        if (realGl()) {
            GL11.glColor3f(r, g, b);
        }
    }

    public static void glColor4f(float r, float g, float b, float a) {
        if (realGl()) {
            GL11.glColor4f(r, g, b, a);
        }
    }

    public static void glColor3d(double r, double g, double b) {
        if (realGl()) {
            GL11.glColor3d(r, g, b);
        }
    }

    public static void glColor4d(double r, double g, double b, double a) {
        if (realGl()) {
            GL11.glColor4d(r, g, b, a);
        }
    }

    public static void glColor3b(byte r, byte g, byte b) {
        if (realGl()) {
            GL11.glColor3b(r, g, b);
        }
    }

    public static void glColor4b(byte r, byte g, byte b, byte a) {
        if (realGl()) {
            GL11.glColor4b(r, g, b, a);
        }
    }

    public static void glColor3ub(byte r, byte g, byte b) {
        if (realGl()) {
            GL11.glColor3ub(r, g, b);
        }
    }

    public static void glColor4ub(byte r, byte g, byte b, byte a) {
        if (realGl()) {
            GL11.glColor4ub(r, g, b, a);
        }
    }

    public static void glColor3i(int r, int g, int b) {
        if (realGl()) {
            GL11.glColor3i(r, g, b);
        }
    }

    public static void glColor4i(int r, int g, int b, int a) {
        if (realGl()) {
            GL11.glColor4i(r, g, b, a);
        }
    }

    public static void glColor3s(short r, short g, short b) {
        if (realGl()) {
            GL11.glColor3s(r, g, b);
        }
    }

    public static void glColor4s(short r, short g, short b, short a) {
        if (realGl()) {
            GL11.glColor4s(r, g, b, a);
        }
    }

    public static void glTexCoord1f(float s) {
        if (realGl()) {
            GL11.glTexCoord1f(s);
        }
    }

    public static void glTexCoord3f(float s, float t, float r) {
        if (realGl()) {
            GL11.glTexCoord3f(s, t, r);
        }
    }

    public static void glTexCoord4f(float s, float t, float r, float q) {
        if (realGl()) {
            GL11.glTexCoord4f(s, t, r, q);
        }
    }

    public static void glTexCoord1d(double s) {
        if (realGl()) {
            GL11.glTexCoord1d(s);
        }
    }

    public static void glTexCoord2d(double s, double t) {
        if (realGl()) {
            GL11.glTexCoord2d(s, t);
        }
    }

    public static void glTexCoord3d(double s, double t, double r) {
        if (realGl()) {
            GL11.glTexCoord3d(s, t, r);
        }
    }

    public static void glTexCoord4d(double s, double t, double r, double q) {
        if (realGl()) {
            GL11.glTexCoord4d(s, t, r, q);
        }
    }

    public static void glTexCoord1i(int s) {
        if (realGl()) {
            GL11.glTexCoord1i(s);
        }
    }

    public static void glTexCoord2i(int s, int t) {
        if (realGl()) {
            GL11.glTexCoord2i(s, t);
        }
    }

    public static void glTexCoord3i(int s, int t, int r) {
        if (realGl()) {
            GL11.glTexCoord3i(s, t, r);
        }
    }

    public static void glTexCoord4i(int s, int t, int r, int q) {
        if (realGl()) {
            GL11.glTexCoord4i(s, t, r, q);
        }
    }

    public static void glNormal3d(double x, double y, double z) {
        if (realGl()) {
            GL11.glNormal3d(x, y, z);
        }
    }

    public static void glNormal3b(byte x, byte y, byte z) {
        if (realGl()) {
            GL11.glNormal3b(x, y, z);
        }
    }

    public static void glNormal3i(int x, int y, int z) {
        if (realGl()) {
            GL11.glNormal3i(x, y, z);
        }
    }

    public static void glMultiTexCoord1f(int target, float s) {
        if (realGl()) {
            GL13.glMultiTexCoord1f(target, s);
        }
    }

    public static void glMultiTexCoord3f(int target, float s, float t, float r) {
        if (realGl()) {
            GL13.glMultiTexCoord3f(target, s, t, r);
        }
    }

    public static void glMultiTexCoord4f(int target, float s, float t, float r, float q) {
        if (realGl()) {
            GL13.glMultiTexCoord4f(target, s, t, r, q);
        }
    }

    public static void glMultiTexCoord1d(int target, double s) {
        if (realGl()) {
            GL13.glMultiTexCoord1d(target, s);
        }
    }

    public static void glMultiTexCoord2d(int target, double s, double t) {
        if (realGl()) {
            GL13.glMultiTexCoord2d(target, s, t);
        }
    }

    public static void glMultiTexCoord3d(int target, double s, double t, double r) {
        if (realGl()) {
            GL13.glMultiTexCoord3d(target, s, t, r);
        }
    }

    public static void glMultiTexCoord4d(int target, double s, double t, double r,
            double q) {
        if (realGl()) {
            GL13.glMultiTexCoord4d(target, s, t, r, q);
        }
    }

    public static void glMultiTexCoord1i(int target, int s) {
        if (realGl()) {
            GL13.glMultiTexCoord1i(target, s);
        }
    }

    public static void glMultiTexCoord2i(int target, int s, int t) {
        if (realGl()) {
            GL13.glMultiTexCoord2i(target, s, t);
        }
    }

    public static void glMultiTexCoord3i(int target, int s, int t, int r) {
        if (realGl()) {
            GL13.glMultiTexCoord3i(target, s, t, r);
        }
    }

    public static void glMultiTexCoord4i(int target, int s, int t, int r, int q) {
        if (realGl()) {
            GL13.glMultiTexCoord4i(target, s, t, r, q);
        }
    }

    public static void glSecondaryColor3f(float r, float g, float b) {
        if (realGl()) {
            GL14.glSecondaryColor3f(r, g, b);
        }
    }

    public static void glSecondaryColor3d(double r, double g, double b) {
        if (realGl()) {
            GL14.glSecondaryColor3d(r, g, b);
        }
    }

    public static void glSecondaryColor3b(byte r, byte g, byte b) {
        if (realGl()) {
            GL14.glSecondaryColor3b(r, g, b);
        }
    }

    public static void glSecondaryColor3ub(byte r, byte g, byte b) {
        if (realGl()) {
            GL14.glSecondaryColor3ub(r, g, b);
        }
    }

    public static void glIndexf(float i) {
        if (realGl()) {
            GL11.glIndexf(i);
        }
    }

    public static void glIndexd(double i) {
        if (realGl()) {
            GL11.glIndexd(i);
        }
    }

    public static void glIndexi(int i) {
        if (realGl()) {
            GL11.glIndexi(i);
        }
    }

    public static void glIndexub(byte i) {
        if (realGl()) {
            GL11.glIndexub(i);
        }
    }

    public static void glIndexs(short i) {
        if (realGl()) {
            GL11.glIndexs(i);
        }
    }

    public static void glIndexMask(int mask) {
        if (realGl()) {
            GL11.glIndexMask(mask);
        }
    }

    public static void glEdgeFlag(boolean flag) {
        if (realGl()) {
            GL11.glEdgeFlag(flag);
        }
    }

    public static void glArrayElement(int index) {
        if (realGl()) {
            GL11.glArrayElement(index);
        }
    }

    public static void glEvalCoord1f(float u) {
        if (realGl()) {
            GL11.glEvalCoord1f(u);
        }
    }

    public static void glEvalCoord2f(float u, float v) {
        if (realGl()) {
            GL11.glEvalCoord2f(u, v);
        }
    }

    public static void glEvalCoord1d(double u) {
        if (realGl()) {
            GL11.glEvalCoord1d(u);
        }
    }

    public static void glEvalCoord2d(double u, double v) {
        if (realGl()) {
            GL11.glEvalCoord2d(u, v);
        }
    }

    public static void glEvalPoint1(int i) {
        if (realGl()) {
            GL11.glEvalPoint1(i);
        }
    }

    public static void glEvalPoint2(int i, int j) {
        if (realGl()) {
            GL11.glEvalPoint2(i, j);
        }
    }

    public static void glEvalMesh1(int mode, int i1, int i2) {
        if (realGl()) {
            GL11.glEvalMesh1(mode, i1, i2);
        }
    }

    public static void glEvalMesh2(int mode, int i1, int i2, int j1, int j2) {
        if (realGl()) {
            GL11.glEvalMesh2(mode, i1, i2, j1, j2);
        }
    }

    // ----- client-array + untracked draw-only state --------------------------------------

    public static void glEnableClientState(int cap) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glEnableClientState(cap);
        }
    }

    public static void glDisableClientState(int cap) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glDisableClientState(cap);
        }
    }

    public static void glClientActiveTexture(int texture) {
        // GL-less: only selects client arrays, which the stub ignores entirely.
        if (realGl() && !com.rustvulkan.GlStub.on) {
            GL13.glClientActiveTexture(texture);
        }
    }

    public static void glVertexPointer(int size, int type, int stride, long offset) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glVertexPointer(size, type, stride, offset);
        }
    }

    // Legacy LWJGL2 (size, stride, buffer) spellings — absent from the compile
    // classpath's GL11, so the real call goes through runtime-bound handles.
    private static final java.lang.invoke.MethodHandle VP_F =
            glBind("glVertexPointer", int.class, int.class, FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle VP_I =
            glBind("glVertexPointer", int.class, int.class, IntBuffer.class);
    private static final java.lang.invoke.MethodHandle VP_B =
            glBind("glVertexPointer", int.class, int.class, ByteBuffer.class);
    private static final java.lang.invoke.MethodHandle VP_S =
            glBind("glVertexPointer", int.class, int.class, java.nio.ShortBuffer.class);
    private static final java.lang.invoke.MethodHandle VP_D =
            glBind("glVertexPointer", int.class, int.class, java.nio.DoubleBuffer.class);

    public static void glVertexPointer(int size, int stride, FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(VP_F, size, stride, pointer);
        }
    }

    public static void glVertexPointer(int size, int stride, IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(VP_I, size, stride, pointer);
        }
    }

    public static void glVertexPointer(int size, int stride, ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(VP_B, size, stride, pointer);
        }
    }

    public static void glVertexPointer(int size, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(VP_S, size, stride, pointer);
        }
    }

    public static void glVertexPointer(int size, int stride,
            java.nio.DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(VP_D, size, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int type, int stride, long offset) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glTexCoordPointer(size, type, stride, offset);
        }
    }

    public static void glTexCoordPointer(int size, int type, int stride,
            FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glTexCoordPointer(size, type, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle TP_D4 =
            glBind("glTexCoordPointer", int.class, int.class, int.class,
                    java.nio.DoubleBuffer.class);

    public static void glTexCoordPointer(int size, int type, int stride,
            DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(TP_D4, size, type, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int type, int stride,
            ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glTexCoordPointer(size, type, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int type, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glTexCoordPointer(size, type, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int type, int stride, long offset) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glColorPointer(size, type, stride, offset);
        }
    }

    public static void glColorPointer(int size, int type, int stride,
            FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glColorPointer(size, type, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int type, int stride,
            ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glColorPointer(size, type, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int type, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glColorPointer(size, type, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int type, int stride,
            IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glColorPointer(size, type, stride, pointer);
        }
    }

    public static void glNormalPointer(int type, int stride, FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glNormalPointer(type, stride, pointer);
        }
    }

    public static void glNormalPointer(int type, int stride, IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glNormalPointer(type, stride, pointer);
        }
    }

    public static void glNormalPointer(int type, int stride, ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glNormalPointer(type, stride, pointer);
        }
    }

    public static void glNormalPointer(int type, int stride, long offset) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glNormalPointer(type, stride, offset);
        }
    }

    private static final java.lang.invoke.MethodHandle IP_I3 =
            glBind("glIndexPointer", int.class, int.class, IntBuffer.class);
    private static final java.lang.invoke.MethodHandle IP_S3 =
            glBind("glIndexPointer", int.class, int.class, java.nio.ShortBuffer.class);

    public static void glIndexPointer(int type, int stride, IntBuffer pointer) {
        if (realGl()) {
            fwd(IP_I3, type, stride, pointer);
        }
    }

    public static void glIndexPointer(int type, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl()) {
            fwd(IP_S3, type, stride, pointer);
        }
    }

    public static void glIndexPointer(int type, int stride, long offset) {
        if (realGl()) {
            GL11.glIndexPointer(type, stride, offset);
        }
    }

    public static void glFogCoordPointer(int type, int stride, FloatBuffer pointer) {
        if (realGl()) {
            GL14.glFogCoordPointer(type, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle FCP_D =
            glBind("org.lwjgl.opengl.GL14", "glFogCoordPointer", int.class, int.class,
                    java.nio.DoubleBuffer.class);

    public static void glFogCoordPointer(int type, int stride, DoubleBuffer pointer) {
        if (realGl()) {
            fwd(FCP_D, type, stride, pointer);
        }
    }

    public static void glFogCoordPointer(int type, int stride, long offset) {
        if (realGl()) {
            GL14.glFogCoordPointer(type, stride, offset);
        }
    }

    public static void glSecondaryColorPointer(int size, int type, int stride,
            FloatBuffer pointer) {
        if (realGl()) {
            GL14.glSecondaryColorPointer(size, type, stride, pointer);
        }
    }

    public static void glSecondaryColorPointer(int size, int type, int stride,
            ByteBuffer pointer) {
        if (realGl()) {
            GL14.glSecondaryColorPointer(size, type, stride, pointer);
        }
    }

    public static void glSecondaryColorPointer(int size, int type, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl()) {
            GL14.glSecondaryColorPointer(size, type, stride, pointer);
        }
    }

    public static void glSecondaryColorPointer(int size, int type, int stride,
            IntBuffer pointer) {
        if (realGl()) {
            GL14.glSecondaryColorPointer(size, type, stride, pointer);
        }
    }

    public static void glSecondaryColorPointer(int size, int type, int stride,
            long offset) {
        if (realGl()) {
            GL14.glSecondaryColorPointer(size, type, stride, offset);
        }
    }

    public static void glColorMaterial(int face, int mode) {
        if (realGl()) {
            GL11.glColorMaterial(face, mode);
        }
    }

    public static void glLineWidth(float width) {
        if (realGl()) {
            GL11.glLineWidth(width);
        }
    }

    public static void glLineStipple(int factor, short pattern) {
        if (realGl()) {
            GL11.glLineStipple(factor, pattern);
        }
    }

    public static void glPointSize(float size) {
        if (realGl()) {
            GL11.glPointSize(size);
        }
    }

    public static void glPolygonMode(int face, int mode) {
        if (realGl()) {
            GL11.glPolygonMode(face, mode);
        }
    }

    public static void glPointParameterf(int pname, float value) {
        if (realGl()) {
            GL14.glPointParameterf(pname, value);
        }
    }

    public static void glPointParameteri(int pname, int value) {
        if (realGl()) {
            GL14.glPointParameteri(pname, value);
        }
    }

    public static void glPointParameterfv(int pname, FloatBuffer params) {
        if (realGl()) {
            GL14.glPointParameterfv(pname, params);
        }
    }

    public static void glPointParameteriv(int pname, IntBuffer params) {
        if (realGl()) {
            GL14.glPointParameteriv(pname, params);
        }
    }

    public static void glHint(int target, int hint) {
        if (realGl()) {
            GL11.glHint(target, hint);
        }
    }

    public static void glFogf(int pname, float value) {
        if (realGl()) {
            GL11.glFogf(pname, value);
        }
    }

    public static void glFogi(int pname, int value) {
        if (realGl()) {
            GL11.glFogi(pname, value);
        }
    }

    public static void glFog(int pname, FloatBuffer params) {
        // LWJGL 3's direct equivalent: the reflective forward boxed and spread its
        // arguments on every call (vanilla sets the fog colour each frame).
        if (realGl()) {
            GL11.glFogfv(pname, params);
        }
    }

    public static void glFog(int pname, IntBuffer params) {
        if (realGl()) {
            GL11.glFogiv(pname, params);
        }
    }

    public static void glFogfv(int pname, FloatBuffer params) {
        glFog(pname, params);
    }

    public static void glFogiv(int pname, IntBuffer params) {
        glFog(pname, params);
    }

    public static void glFogCoordf(float value) {
        if (realGl()) {
            GL14.glFogCoordf(value);
        }
    }

    public static void glFogCoordd(double value) {
        if (realGl()) {
            GL14.glFogCoordd(value);
        }
    }

    public static void glFogCoordfv(FloatBuffer value) {
        if (realGl()) {
            GL14.glFogCoordfv(value);
        }
    }

    public static void glFogCoorddv(DoubleBuffer value) {
        if (realGl()) {
            GL14.glFogCoorddv(value);
        }
    }

    public static void glTexGeni(int coord, int pname, int value) {
        if (realGl()) {
            GL11.glTexGeni(coord, pname, value);
        }
    }

    public static void glTexGenf(int coord, int pname, float value) {
        if (realGl()) {
            GL11.glTexGenf(coord, pname, value);
        }
    }

    public static void glTexGend(int coord, int pname, double value) {
        if (realGl()) {
            GL11.glTexGend(coord, pname, value);
        }
    }

    public static void glTexGeniv(int coord, int pname, IntBuffer params) {
        if (realGl()) {
            GL11.glTexGeniv(coord, pname, params);
        }
    }

    public static void glTexGenfv(int coord, int pname, FloatBuffer params) {
        if (realGl()) {
            GL11.glTexGenfv(coord, pname, params);
        }
    }

    public static void glTexGendv(int coord, int pname, DoubleBuffer params) {
        if (realGl()) {
            GL11.glTexGendv(coord, pname, params);
        }
    }

    public static void glTexGen(int coord, int pname, IntBuffer params) {
        glTexGeniv(coord, pname, params);
    }

    public static void glTexGen(int coord, int pname, FloatBuffer params) {
        glTexGenfv(coord, pname, params);
    }

    public static void glTexGen(int coord, int pname, DoubleBuffer params) {
        glTexGendv(coord, pname, params);
    }

    public static void glMateriali(int face, int pname, int value) {
        if (realGl()) {
            GL11.glMateriali(face, pname, value);
        }
    }

    public static void glMaterialf(int face, int pname, float value) {
        if (realGl()) {
            GL11.glMaterialf(face, pname, value);
        }
    }

    public static void glMaterialiv(int face, int pname, IntBuffer params) {
        if (realGl()) {
            GL11.glMaterialiv(face, pname, params);
        }
    }

    public static void glClipPlane(int plane, DoubleBuffer equation) {
        if (realGl()) {
            GL11.glClipPlane(plane, equation);
        }
    }

    public static void glRasterPos2f(float x, float y) {
        if (realGl()) {
            GL11.glRasterPos2f(x, y);
        }
    }

    public static void glRasterPos3f(float x, float y, float z) {
        if (realGl()) {
            GL11.glRasterPos3f(x, y, z);
        }
    }

    public static void glRasterPos4f(float x, float y, float z, float w) {
        if (realGl()) {
            GL11.glRasterPos4f(x, y, z, w);
        }
    }

    public static void glRasterPos2d(double x, double y) {
        if (realGl()) {
            GL11.glRasterPos2d(x, y);
        }
    }

    public static void glRasterPos3d(double x, double y, double z) {
        if (realGl()) {
            GL11.glRasterPos3d(x, y, z);
        }
    }

    public static void glRasterPos4d(double x, double y, double z, double w) {
        if (realGl()) {
            GL11.glRasterPos4d(x, y, z, w);
        }
    }

    public static void glRasterPos2i(int x, int y) {
        if (realGl()) {
            GL11.glRasterPos2i(x, y);
        }
    }

    public static void glRasterPos3i(int x, int y, int z) {
        if (realGl()) {
            GL11.glRasterPos3i(x, y, z);
        }
    }

    public static void glRasterPos4i(int x, int y, int z, int w) {
        if (realGl()) {
            GL11.glRasterPos4i(x, y, z, w);
        }
    }

    public static void glWindowPos2f(float x, float y) {
        if (realGl()) {
            GL14.glWindowPos2f(x, y);
        }
    }

    public static void glWindowPos3f(float x, float y, float z) {
        if (realGl()) {
            GL14.glWindowPos3f(x, y, z);
        }
    }

    public static void glWindowPos2d(double x, double y) {
        if (realGl()) {
            GL14.glWindowPos2d(x, y);
        }
    }

    public static void glWindowPos3d(double x, double y, double z) {
        if (realGl()) {
            GL14.glWindowPos3d(x, y, z);
        }
    }

    public static void glWindowPos2i(int x, int y) {
        if (realGl()) {
            GL14.glWindowPos2i(x, y);
        }
    }

    public static void glWindowPos3i(int x, int y, int z) {
        if (realGl()) {
            GL14.glWindowPos3i(x, y, z);
        }
    }

    public static void glSampleCoverage(float value, boolean invert) {
        if (realGl()) {
            GL13.glSampleCoverage(value, invert);
        }
    }

    // ----- LWJGL3 spelling variants (explicit format/type + typed pointers) ---------------

    public static void glDrawPixels(int w, int h, int format, int type,
            ByteBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, format, type, pixels);
        }
    }

    public static void glDrawPixels(int w, int h, int format, int type,
            IntBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, format, type, pixels);
        }
    }

    public static void glDrawPixels(int w, int h, int format, int type,
            java.nio.ShortBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, format, type, pixels);
        }
    }

    public static void glDrawPixels(int w, int h, int format, int type,
            java.nio.FloatBuffer pixels) {
        if (realGl()) {
            GL11.glDrawPixels(w, h, format, type, pixels);
        }
    }

    public static void glVertexPointer(int size, int type, int stride,
            ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glVertexPointer(size, type, stride, pointer);
        }
    }

    public static void glVertexPointer(int size, int type, int stride,
            FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glVertexPointer(size, type, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle VP_D4 =
            glBind("glVertexPointer", int.class, int.class, int.class,
                    java.nio.DoubleBuffer.class);

    public static void glVertexPointer(int size, int type, int stride,
            java.nio.DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(VP_D4, size, type, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int type, int stride,
            IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glTexCoordPointer(size, type, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle CP_D4 =
            glBind("glColorPointer", int.class, int.class, int.class,
                    java.nio.DoubleBuffer.class);

    public static void glColorPointer(int size, int type, int stride,
            DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(CP_D4, size, type, stride, pointer);
        }
    }

    public static void glNormalPointer(int type, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            GL11.glNormalPointer(type, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle NP_D3 =
            glBind("glNormalPointer", int.class, int.class,
                    java.nio.DoubleBuffer.class);

    public static void glNormalPointer(int type, int stride,
            java.nio.DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(NP_D3, type, stride, pointer);
        }
    }

    public static void glIndexPointer(int type, int stride, ByteBuffer pointer) {
        if (realGl()) {
            GL11.glIndexPointer(type, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle TP_F =
            glBind("glTexCoordPointer", int.class, int.class, FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle TP_I =
            glBind("glTexCoordPointer", int.class, int.class, IntBuffer.class);
    private static final java.lang.invoke.MethodHandle TP_B =
            glBind("glTexCoordPointer", int.class, int.class, ByteBuffer.class);
    private static final java.lang.invoke.MethodHandle TP_S =
            glBind("glTexCoordPointer", int.class, int.class, java.nio.ShortBuffer.class);
    private static final java.lang.invoke.MethodHandle TP_D =
            glBind("glTexCoordPointer", int.class, int.class, java.nio.DoubleBuffer.class);

    public static void glTexCoordPointer(int size, int stride, FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(TP_F, size, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int stride, IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(TP_I, size, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int stride, ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(TP_B, size, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(TP_S, size, stride, pointer);
        }
    }

    public static void glTexCoordPointer(int size, int stride,
            java.nio.DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(TP_D, size, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle CP_F =
            glBind("glColorPointer", int.class, int.class, FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle CP_I =
            glBind("glColorPointer", int.class, int.class, IntBuffer.class);
    private static final java.lang.invoke.MethodHandle CP_B =
            glBind("glColorPointer", int.class, int.class, ByteBuffer.class);
    private static final java.lang.invoke.MethodHandle CP_S =
            glBind("glColorPointer", int.class, int.class, java.nio.ShortBuffer.class);
    private static final java.lang.invoke.MethodHandle CP_D =
            glBind("glColorPointer", int.class, int.class, java.nio.DoubleBuffer.class);

    public static void glColorPointer(int size, int stride, FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(CP_F, size, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int stride, IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(CP_I, size, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int stride, ByteBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(CP_B, size, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(CP_S, size, stride, pointer);
        }
    }

    public static void glColorPointer(int size, int stride,
            java.nio.DoubleBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(CP_D, size, stride, pointer);
        }
    }

    private static final java.lang.invoke.MethodHandle NP_F2 =
            glBind("glNormalPointer", int.class, FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle NP_I2 =
            glBind("glNormalPointer", int.class, IntBuffer.class);

    public static void glNormalPointer(int stride, FloatBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(NP_F2, stride, pointer);
        }
    }

    public static void glNormalPointer(int stride, IntBuffer pointer) {
        if (realGl() && !com.rustvulkan.GlStub.on) { // GL-less: stub no-op, untracked
            fwd(NP_I2, stride, pointer);
        }
    }

    public static void glEdgeFlagPointer(int stride, ByteBuffer pointer) {
        if (realGl()) {
            GL11.glEdgeFlagPointer(stride, pointer);
        }
    }

    public static void glEdgeFlagPointer(int stride, long offset) {
        if (realGl()) {
            GL11.glEdgeFlagPointer(stride, offset);
        }
    }

    public static void glInterleavedArrays(int format, int stride,
            ByteBuffer pointer) {
        if (realGl()) {
            GL11.glInterleavedArrays(format, stride, pointer);
        }
    }

    public static void glInterleavedArrays(int format, int stride,
            FloatBuffer pointer) {
        if (realGl()) {
            GL11.glInterleavedArrays(format, stride, pointer);
        }
    }

    public static void glInterleavedArrays(int format, int stride,
            IntBuffer pointer) {
        if (realGl()) {
            GL11.glInterleavedArrays(format, stride, pointer);
        }
    }

    public static void glInterleavedArrays(int format, int stride,
            java.nio.ShortBuffer pointer) {
        if (realGl()) {
            GL11.glInterleavedArrays(format, stride, pointer);
        }
    }

    public static void glInterleavedArrays(int format, int stride,
            java.nio.DoubleBuffer pointer) {
        if (realGl()) {
            GL11.glInterleavedArrays(format, stride, pointer);
        }
    }
}
