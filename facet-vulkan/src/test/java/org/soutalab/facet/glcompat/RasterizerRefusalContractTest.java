package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.FramebufferViewportState;
import org.soutalab.facet.vulkan.GlsmImmediateState;
import org.soutalab.facet.vulkan.GlsmIndexedRasterState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Refusal contracts for the raster state setters: an invalid enum/value records the
 * GL error on the shared executor slot and leaves the GLSM cache, the Lane 2 mirror
 * ledger, the capture seats and the diagnostic counters unchanged. Valid calls still
 * land, and display-list replays keep the record-before-guard convention (GL_COMPILE
 * records without a compile-time error; replay records the error).
 */
final class RasterizerRefusalContractTest {

    private static final int GL_FRONT = 0x0404;
    private static final int GL_BACK = 0x0405;
    private static final int GL_CW = 0x0900;
    private static final int GL_CCW = 0x0901;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_CULL_FACE_MODE = 0x0B45;
    private static final int GL_FRONT_FACE = 0x0B46;
    private static final int GL_SHADE_MODEL = 0x0B54;
    private static final int GL_VIEWPORT = 0x0BA2;
    private static final int GL_LINE_WIDTH = 0x0B21;
    private static final int GL_POINT_SIZE = 0x0B11;
    private static final int GL_COMPILE = 0x1300;

    private static final class CaptureHarness implements AutoCloseable {
        private final DirectGlCaptureEntry stub;
        private final Field installed;
        private final DirectGlCaptureEntry previous;

        CaptureHarness() throws Exception {
            var constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            this.stub = constructor.newInstance();
            this.installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
            this.installed.setAccessible(true);
            this.previous = (DirectGlCaptureEntry) this.installed.get(null);
            this.installed.set(null, this.stub);
        }

        void call(String name, long... callArgs) throws Exception {
            Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                    "dispatchArgs", GlFn.class, long[].class);
            dispatch.setAccessible(true);
            long[] args = new long[16];
            System.arraycopy(callArgs, 0, args, 0, callArgs.length);
            dispatch.invoke(this.stub, DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
        }

        @Override
        public void close() throws Exception {
            this.installed.set(null, this.previous);
        }
    }

    private static long bits(float value) {
        return Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
    }

    private static int[] viewportOf(FramebufferViewportState viewport) {
        return new int[] {viewport.x(), viewport.y(), viewport.width(), viewport.height()};
    }

    private static int[] glsmViewportOf(GLContextState ctx) {
        return new int[] {ctx.viewportState.x, ctx.viewportState.y,
                ctx.viewportState.width, ctx.viewportState.height};
    }

    private static int[] trackerViewport() {
        IntBuffer out = IntBuffer.allocate(4);
        DirectGlExecutor.EXECUTOR.getInteger(GL_VIEWPORT, out);
        return new int[] {out.get(0), out.get(1), out.get(2), out.get(3)};
    }

    private static int[] trackerScissor() throws Exception {
        Field runtimeField = DirectGlExecutor.class.getDeclaredField("runtime");
        runtimeField.setAccessible(true);
        Object runtime = runtimeField.get(DirectGlExecutor.EXECUTOR);
        Field trackerField = runtime.getClass().getDeclaredField("stateTracker");
        trackerField.setAccessible(true);
        Object tracker = trackerField.get(runtime);
        Field scissorField = tracker.getClass().getDeclaredField("scissor");
        scissorField.setAccessible(true);
        return ((int[]) scissorField.get(tracker)).clone();
    }

    private static void restoreViewportSeats(int[] glsm, int[] capture, boolean captureSeen, int[] tracker) {
        GLContextState ctx = GLStateManager.ctx();
        ctx.viewportState.setViewPort(glsm[0], glsm[1], glsm[2], glsm[3]);
        FramebufferViewportState viewport = FramebufferViewportState.current();
        if (captureSeen) {
            viewport.set(capture[0], capture[1], capture[2], capture[3]);
        } else {
            viewport.initialize(capture[0], capture[1], capture[2], capture[3]);
        }
        DirectGlExecutor.EXECUTOR.viewport(tracker[0], tracker[1], tracker[2], tracker[3]);
    }

    @Test
    void invalidCullAndFrontFaceLeaveEveryMirrorUnchangedAndRecordInvalidEnum() throws Exception {
        NativeRasterState raster = NativeRasterState.current();
        RenderStateTable table = RenderStateTable.current();
        Lane2StateMirror mirror = Lane2StateMirror.current();
        GLContextState ctx = GLStateManager.ctx();
        boolean savedCullEnabled = raster.cullEnabled();
        int savedCullFace = raster.cullFace();
        int savedFrontFace = raster.frontFace();
        int savedGlsmCull = ctx.polygonState.getCullFaceMode();
        int savedGlsmFront = ctx.polygonState.getFrontFace();
        int savedTrackerCull = DirectGlExecutor.EXECUTOR.getInteger(GL_CULL_FACE_MODE);
        int savedTrackerFront = DirectGlExecutor.EXECUTOR.getInteger(GL_FRONT_FACE);
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            raster.beforeChange(null);
            raster.cullEnabled(true);
            NativeRasterState.glCullFace(GL_FRONT);
            NativeRasterState.glFrontFace(GL_CW);
            DirectGlExecutor.EXECUTOR.getError();

            assertEquals(GL_FRONT, GLSMQueries.glGetInteger(GL_CULL_FACE_MODE));
            assertEquals(GL_CW, GLSMQueries.glGetInteger(GL_FRONT_FACE));
            assertEquals(GL_FRONT, raster.cullFace());
            assertEquals(GL_CW, raster.frontFace());
            assertEquals(GL_FRONT, table.cullFace());
            long version = raster.version();
            int key = mirror.register().key().value();

            GLSMRasterizer.glCullFace(0);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined cull face records GL_INVALID_ENUM");
            assertEquals(GL_FRONT, GLSMQueries.glGetInteger(GL_CULL_FACE_MODE),
                    "a refused cull face leaves the GLSM cache unchanged");
            assertEquals(GL_FRONT, raster.cullFace(),
                    "a refused cull face leaves the Lane 2 ledger unchanged");
            assertEquals(version, raster.version(),
                    "a refused cull face is not a state change");
            assertEquals(key, mirror.register().key().value(),
                    "a refused cull face leaves the Lane 2 key unchanged");

            NativeRasterState.glCullFace(GL_CW);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the raw glCullFace route records GL_INVALID_ENUM");
            assertEquals(GL_FRONT, raster.cullFace(),
                    "the raw glCullFace route must not move the ledger on refusal");

            GLSMRasterizer.glFrontFace(GL_FRONT);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined winding records GL_INVALID_ENUM");
            assertEquals(GL_CW, GLSMQueries.glGetInteger(GL_FRONT_FACE),
                    "a refused winding leaves the GLSM cache unchanged");
            assertEquals(GL_CW, raster.frontFace(),
                    "a refused winding leaves the Lane 2 ledger unchanged");
            assertEquals(version, raster.version(),
                    "a refused winding is not a state change");

            NativeRasterState.glFrontFace(0x0902);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the raw glFrontFace route records GL_INVALID_ENUM");
            assertEquals(GL_CW, raster.frontFace(),
                    "the raw glFrontFace route must not move the ledger on refusal");

            try (CaptureHarness capture = new CaptureHarness()) {
                capture.call("glCullFace", 0x0406L);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "captured glCullFace records GL_INVALID_ENUM");
                assertEquals(GL_FRONT, raster.cullFace(),
                        "captured glCullFace must not move the ledger on refusal");
                capture.call("glFrontFace", GL_FRONT);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "captured glFrontFace records GL_INVALID_ENUM");
                assertEquals(GL_CW, raster.frontFace(),
                        "captured glFrontFace must not move the ledger on refusal");
            }
            assertEquals(version, raster.version(),
                    "neither route is a state change on refusal");
            assertEquals(key, mirror.register().key().value());

            NativeRasterState.glCullFace(GL_BACK);
            NativeRasterState.glFrontFace(GL_CCW);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid cull/winding calls record no error");
            assertEquals(GL_BACK, GLSMQueries.glGetInteger(GL_CULL_FACE_MODE));
            assertEquals(GL_CCW, GLSMQueries.glGetInteger(GL_FRONT_FACE));
            assertEquals(GL_BACK, raster.cullFace());
            assertEquals(GL_CCW, raster.frontFace());
            assertEquals(GL_BACK, table.cullFace());
        } finally {
            raster.cullEnabled(savedCullEnabled);
            raster.cullFace(savedCullFace);
            raster.frontFace(savedFrontFace);
            ctx.polygonState.setCullFaceMode(savedGlsmCull);
            ctx.polygonState.setFrontFace(savedGlsmFront);
            DirectGlExecutor.EXECUTOR.cullFace(savedTrackerCull);
            DirectGlExecutor.EXECUTOR.frontFace(savedTrackerFront);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void negativeScissorLeavesMirrorCounterAndGlsmStateUnchanged() throws Exception {
        NativeRasterState raster = NativeRasterState.current();
        GLContextState ctx = GLStateManager.ctx();
        int[] savedBox = raster.scissorBox();
        int savedGlsmX = ctx.scissorState.x;
        int savedGlsmY = ctx.scissorState.y;
        int savedGlsmWidth = ctx.scissorState.width;
        int savedGlsmHeight = ctx.scissorState.height;
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        int[] savedTrackerBox = trackerScissor();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            raster.beforeChange(null);
            NativeRasterState.glScissor(5, 6, 100, 50);
            DirectGlExecutor.EXECUTOR.getError();
            int[] baselineBox = raster.scissorBox().clone();
            long baselineCalls = raster.scissorCallCount();
            long baselineVersion = raster.version();

            NativeRasterState.glScissor(1, 2, -10, 50);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw negative scissor width records GL_INVALID_VALUE");
            assertArrayEquals(baselineBox, raster.scissorBox(),
                    "raw negative scissor width leaves the ledger box unchanged");
            assertEquals(baselineCalls, raster.scissorCallCount(),
                    "raw negative scissor width is not counted");
            assertEquals(baselineVersion, raster.version(),
                    "raw negative scissor width is not a state change");
            assertEquals(5, ctx.scissorState.x);
            assertEquals(6, ctx.scissorState.y);
            assertEquals(100, ctx.scissorState.width);
            assertEquals(50, ctx.scissorState.height);

            NativeRasterState.glScissor(1, 2, 100, -50);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw negative scissor height records GL_INVALID_VALUE");
            assertArrayEquals(baselineBox, raster.scissorBox());
            assertEquals(baselineCalls, raster.scissorCallCount());
            assertEquals(100, ctx.scissorState.width);
            assertEquals(50, ctx.scissorState.height);

            try (CaptureHarness capture = new CaptureHarness()) {
                capture.call("glScissor", 3L, 4L, 90L, -60L);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "captured negative scissor records GL_INVALID_VALUE");
                assertArrayEquals(baselineBox, raster.scissorBox(),
                        "captured negative scissor leaves the mirror box unchanged");
                assertEquals(baselineCalls, raster.scissorCallCount(),
                        "captured negative scissor is not counted");
                assertEquals(baselineVersion, raster.version());

                capture.call("glScissor", 7L, 8L, 90L, 60L);
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "a valid captured scissor records no error");
                assertArrayEquals(new int[] {7, 8, 90, 60}, raster.scissorBox(),
                        "a valid captured scissor still moves the mirror box");
                assertEquals(baselineCalls + 1, raster.scissorCallCount(),
                        "a valid captured scissor is still counted");
                assertEquals(7, ctx.scissorState.x);
                assertEquals(8, ctx.scissorState.y);
                assertEquals(90, ctx.scissorState.width);
                assertEquals(60, ctx.scissorState.height);
            }
        } finally {
            int[] box = savedBox != null ? savedBox : new int[] {0, 0, 1280, 720};
            raster.scissor(box[0], box[1], box[2], box[3]);
            ctx.scissorState.setScissor(savedGlsmX, savedGlsmY, savedGlsmWidth, savedGlsmHeight);
            DirectGlExecutor.EXECUTOR.scissor(
                    savedTrackerBox[0], savedTrackerBox[1], savedTrackerBox[2], savedTrackerBox[3]);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void negativeViewportRecordsInvalidValueAndLeavesGlsmTrackerAndCaptureUnchanged() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        FramebufferViewportState viewport = FramebufferViewportState.current();
        int[] savedGlsm = glsmViewportOf(ctx);
        int[] savedCapture = viewportOf(viewport);
        boolean savedCaptureSeen = viewport.seen();
        int[] savedTracker = trackerViewport();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            ctx.viewportState.setViewPort(0, 0, 0, 0);
            GLSMRasterizer.glViewport(10, 20, 640, 480);
            DirectGlExecutor.EXECUTOR.getError();
            assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx));
            assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport));
            assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport());

            GLSMRasterizer.glViewport(0, 0, -1, 480);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "negative viewport width records GL_INVALID_VALUE");
            assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx),
                    "negative viewport leaves the GLSM cache unchanged");
            assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport),
                    "negative viewport leaves the capture rectangle unchanged");
            assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport(),
                    "negative viewport leaves the tracker viewport unchanged");

            GLSMRasterizer.glViewport(0, 0, 640, -1);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "negative viewport height records GL_INVALID_VALUE");
            assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx));
            assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport));
            assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport());

            try (CaptureHarness capture = new CaptureHarness()) {
                capture.call("glViewport", 0L, 0L, -640L, 480L);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "captured negative viewport records GL_INVALID_VALUE");
                assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx),
                        "captured negative viewport leaves the GLSM cache unchanged");
                assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport),
                        "captured negative viewport leaves the capture rectangle unchanged");
                assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport(),
                        "captured negative viewport leaves the tracker viewport unchanged");

                capture.call("glViewport", 1L, 2L, 300L, 200L);
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "a valid captured viewport records no error");
                assertArrayEquals(new int[] {1, 2, 300, 200}, glsmViewportOf(ctx),
                        "a valid captured viewport updates the GLSM cache");
                assertArrayEquals(new int[] {1, 2, 300, 200}, viewportOf(viewport),
                        "a valid captured viewport updates the capture rectangle");
                assertArrayEquals(new int[] {1, 2, 300, 200}, trackerViewport(),
                        "a valid captured viewport updates the tracker");
            }
        } finally {
            restoreViewportSeats(savedGlsm, savedCapture, savedCaptureSeen, savedTracker);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void nonPositiveLineWidthAndPointSizeLeaveEverySeatUnchangedAndCaptureQueriesAnswerSetValue() throws Exception {
        GLContextState ctx = GLStateManager.ctx();
        GlsmImmediateState immediate = GlsmImmediateState.current();
        float savedCtxLine = ctx.lineState.getWidth();
        float savedCtxPoint = ctx.pointState.getSize();
        float savedImmediateLine = immediate.lineWidth();
        float savedImmediatePoint = immediate.pointSize();
        float savedTrackerLine = DirectGlExecutor.EXECUTOR.getFloat(GL_LINE_WIDTH);
        float savedTrackerPoint = DirectGlExecutor.EXECUTOR.getFloat(GL_POINT_SIZE);
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            GLSMRasterizer.glLineWidth(2.5f);
            GLSMRasterizer.glPointSize(3.5f);
            DirectGlExecutor.EXECUTOR.getError();
            float baselineTrackerLine = DirectGlExecutor.EXECUTOR.getFloat(GL_LINE_WIDTH);

            for (float bad : new float[] {0.0f, -1.0f, Float.NaN, Float.POSITIVE_INFINITY}) {
                GLSMRasterizer.glLineWidth(bad);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "a non-positive/non-finite line width records GL_INVALID_VALUE");
                assertEquals(2.5f, ctx.lineState.getWidth(), 1e-6f,
                        "a refused line width leaves the GLSM cache unchanged");
                assertEquals(2.5f, immediate.lineWidth(), 1e-6f,
                        "a refused line width leaves GlsmImmediateState unchanged");
                assertEquals(baselineTrackerLine, DirectGlExecutor.EXECUTOR.getFloat(GL_LINE_WIDTH), 1e-6f,
                        "a refused line width leaves the tracker unchanged");

                GLSMRasterizer.glPointSize(bad);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "a non-positive/non-finite point size records GL_INVALID_VALUE");
                assertEquals(3.5f, ctx.pointState.getSize(), 1e-6f,
                        "a refused point size leaves the GLSM cache unchanged");
                assertEquals(3.5f, immediate.pointSize(), 1e-6f,
                        "a refused point size leaves GlsmImmediateState unchanged");
                assertEquals(3.5f, DirectGlExecutor.EXECUTOR.getFloat(GL_POINT_SIZE), 1e-6f,
                        "a refused point size leaves the tracker unchanged");
            }

            FloatBuffer out = MemoryUtil.memAllocFloat(1);
            try (CaptureHarness capture = new CaptureHarness()) {
                capture.call("glLineWidth", bits(-2.0f));
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "captured negative line width records GL_INVALID_VALUE");
                assertEquals(2.5f, immediate.lineWidth(), 1e-6f);
                capture.call("glPointSize", bits(0.0f));
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "captured zero point size records GL_INVALID_VALUE");
                assertEquals(3.5f, immediate.pointSize(), 1e-6f);

                capture.call("glLineWidth", bits(4.0f));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                assertEquals(4.0f, ctx.lineState.getWidth(), 1e-6f);
                assertEquals(4.0f, immediate.lineWidth(), 1e-6f,
                        "captured valid line width reaches GlsmImmediateState");
                capture.call("glGetFloatv", GL_LINE_WIDTH, MemoryUtil.memAddress(out));
                assertEquals(4.0f, out.get(0), 1e-6f,
                        "capture glGetFloatv(GL_LINE_WIDTH) answers the set width");

                capture.call("glPointSize", bits(5.25f));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                assertEquals(5.25f, ctx.pointState.getSize(), 1e-6f);
                assertEquals(5.25f, immediate.pointSize(), 1e-6f,
                        "captured valid point size reaches GlsmImmediateState");
                capture.call("glGetFloatv", GL_POINT_SIZE, MemoryUtil.memAddress(out));
                assertEquals(5.25f, out.get(0), 1e-6f,
                        "capture glGetFloatv(GL_POINT_SIZE) answers the set size");
                assertEquals(5.25f, GLSMQueries.glGetFloat(GL11.GL_POINT_SIZE), 1e-6f,
                        "the GLSM query seat answers the captured set size");
            } finally {
                MemoryUtil.memFree(out);
            }
        } finally {
            ctx.lineState.setWidth(savedCtxLine);
            ctx.pointState.setSize(savedCtxPoint);
            immediate.lineWidth(savedImmediateLine);
            immediate.pointSize(savedImmediatePoint);
            DirectGlExecutor.EXECUTOR.lineWidth(savedTrackerLine);
            DirectGlExecutor.EXECUTOR.pointSize(savedTrackerPoint);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void refusedRasterCommandsCompileWithoutErrorAndRecordOnReplay() {
        int shadeListId = 780231;
        int viewportListId = 780232;
        int savedShade = GLSMQueries.glGetInteger(GL_SHADE_MODEL);
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            GLSMRasterizer.glShadeModel(GL11.GL_FLAT);
            DirectGlExecutor.EXECUTOR.getError();

            DisplayListManager.glNewList(shadeListId, GL_COMPILE);
            GLSMRasterizer.glShadeModel(0x1D01 + 0x100);
            DisplayListManager.glEndList();
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused shade model records no error");
            assertEquals(GL11.GL_FLAT, GLSMQueries.glGetInteger(GL_SHADE_MODEL));
            DisplayListManager.glCallList(shadeListId);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused shade model records GL_INVALID_ENUM");
            assertEquals(GL11.GL_FLAT, GLSMQueries.glGetInteger(GL_SHADE_MODEL),
                    "replaying a refused shade model leaves the GLSM cache unchanged");

            DisplayListManager.glNewList(viewportListId, GL_COMPILE);
            GLSMRasterizer.glViewport(0, 0, -1, 480);
            DisplayListManager.glEndList();
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused viewport records no error");
            DisplayListManager.glCallList(viewportListId);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused viewport records GL_INVALID_VALUE");
        } finally {
            DisplayListManager.glDeleteLists(shadeListId, 1);
            DisplayListManager.glDeleteLists(viewportListId, 1);
            DisplayListManager.abortIfLeaked();
            GLSMRasterizer.glShadeModel(savedShade);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void refusedIndexedViewportAndScissorRecordInvalidValueWithoutMovingSeats() throws Exception {
        FramebufferViewportState viewport = FramebufferViewportState.current();
        NativeRasterState raster = NativeRasterState.current();
        GlsmIndexedRasterState indexed = GlsmIndexedRasterState.current();
        int[] savedGlsm = glsmViewportOf(GLStateManager.ctx());
        int[] savedCapture = viewportOf(viewport);
        boolean savedCaptureSeen = viewport.seen();
        int[] savedTracker = trackerViewport();
        int[] savedBox = raster.scissorBox();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        int syntheticIndex = 0x7B25_0021;
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            raster.beforeChange(null);
            DirectGlExecutor.EXECUTOR.getError();
            DirectGlCaptureEntry.viewportIndexed(0, 10f, 20f, 800f, 600f);
            DirectGlCaptureEntry.scissorIndexed(0, 1, 2, 300, 400);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            int[] baselineBox = raster.scissorBox().clone();
            int[] baselineViewport = viewportOf(viewport);
            long baselineCalls = raster.scissorCallCount();
            long baselineVersion = indexed.version();

            DirectGlCaptureEntry.viewportIndexed(0, 99f, 77f, -640f, 480f);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a negative indexed viewport width records GL_INVALID_VALUE");
            assertArrayEquals(baselineViewport, viewportOf(viewport),
                    "a refused indexed viewport leaves the scalar capture seat unchanged");
            assertEquals(baselineVersion, indexed.version(),
                    "a refused indexed viewport does not bump the replay version");

            DirectGlCaptureEntry.viewportIndexed(-1, 1f, 2f, 300f, 400f);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a negative indexed viewport index records GL_INVALID_VALUE");
            assertArrayEquals(baselineViewport, viewportOf(viewport));

            DirectGlCaptureEntry.scissorIndexed(0, 9, 9, -300, 400);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a negative indexed scissor width records GL_INVALID_VALUE");
            assertEquals(baselineCalls, raster.scissorCallCount(),
                    "a refused indexed scissor is not counted");
            assertArrayEquals(baselineBox, raster.scissorBox(),
                    "a refused indexed scissor leaves the scalar box unchanged");
            assertEquals(baselineVersion, indexed.version(),
                    "a refused indexed scissor does not bump the replay version");

            DirectGlCaptureEntry.scissorIndexed(-1, 9, 9, 300, 400);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a negative indexed scissor index records GL_INVALID_VALUE");
            assertEquals(baselineCalls, raster.scissorCallCount());
            assertArrayEquals(baselineBox, raster.scissorBox());

            try (CaptureHarness capture = new CaptureHarness()) {
                capture.call("glViewportIndexedf", 0L, bits(0f), bits(0f), bits(-1f), bits(480f));
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "captured negative indexed viewport records GL_INVALID_VALUE");
                assertArrayEquals(baselineViewport, viewportOf(viewport));
                capture.call("glScissorIndexed", 0L, 9L, 9L, 300L, -1L);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "captured negative indexed scissor records GL_INVALID_VALUE");
                assertEquals(baselineCalls, raster.scissorCallCount());
                assertArrayEquals(baselineBox, raster.scissorBox());
            }

            DirectGlCaptureEntry.viewportIndexed(syntheticIndex, 1f, 2f, 300f, 400f);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a valid indexed viewport still records no error");
            DirectGlCaptureEntry.scissorIndexed(syntheticIndex, 3, 4, 50, 60);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a valid indexed scissor still records no error");
            assertArrayEquals(baselineViewport, viewportOf(viewport),
                    "a synthetic-index viewport does not move the scalar capture seat");
            assertArrayEquals(baselineBox, raster.scissorBox(),
                    "a synthetic-index scissor does not move the scalar box");
            assertEquals(baselineCalls, raster.scissorCallCount());
        } finally {
            restoreViewportSeats(savedGlsm, savedCapture, savedCaptureSeen, savedTracker);
            int[] box = savedBox != null ? savedBox : new int[] {0, 0, 1280, 720};
            raster.scissor(box[0], box[1], box[2], box[3]);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
