package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.FramebufferViewportState;
import org.soutalab.facet.vulkan.GlsmImmediateState;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * The raw hint raster routes (glLineWidth, glPointSize, glViewport, glViewportIndexed and
 * glScissorIndexed) converge on the GLSM validation/error path: a refused value records
 * GL_INVALID_VALUE and leaves every seat unchanged, while a valid call still updates the
 * GLSM cache, the tracker and the capture/immediate ledgers consistently.
 */
final class FacetGllessHintRasterRefusalContractTest {

    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_LINE_WIDTH = 0x0B21;
    private static final int GL_POINT_SIZE = 0x0B11;
    private static final int GL_VIEWPORT = 0x0BA2;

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

    @Test
    void hintLineWidthAndPointSizeRefusalsRecordInvalidValueAndLeaveSeatsUnchanged() {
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
            DirectGlExecutor.EXECUTOR.getError();
            FacetGllessHint.glLineWidth(2.5f);
            FacetGllessHint.glPointSize(3.5f);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            float baselineTrackerLine = DirectGlExecutor.EXECUTOR.getFloat(GL_LINE_WIDTH);

            for (float bad : new float[] {0.0f, -1.0f, Float.NaN, Float.POSITIVE_INFINITY}) {
                FacetGllessHint.glLineWidth(bad);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "hint non-positive/non-finite line width records GL_INVALID_VALUE");
                assertEquals(2.5f, immediate.lineWidth(), 1e-6f,
                        "hint refused line width leaves GlsmImmediateState unchanged");
                assertEquals(2.5f, ctx.lineState.getWidth(), 1e-6f,
                        "hint refused line width leaves the GLSM cache unchanged");
                assertEquals(baselineTrackerLine, DirectGlExecutor.EXECUTOR.getFloat(GL_LINE_WIDTH), 1e-6f,
                        "hint refused line width leaves the tracker unchanged");

                FacetGllessHint.glPointSize(bad);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "hint non-positive/non-finite point size records GL_INVALID_VALUE");
                assertEquals(3.5f, immediate.pointSize(), 1e-6f,
                        "hint refused point size leaves GlsmImmediateState unchanged");
                assertEquals(3.5f, ctx.pointState.getSize(), 1e-6f,
                        "hint refused point size leaves the GLSM cache unchanged");
                assertEquals(3.5f, DirectGlExecutor.EXECUTOR.getFloat(GL_POINT_SIZE), 1e-6f,
                        "hint refused point size leaves the tracker unchanged");
            }

            FacetGllessHint.glLineWidth(4.0f);
            FacetGllessHint.glPointSize(5.25f);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(4.0f, immediate.lineWidth(), 1e-6f,
                    "valid hint line width reaches GlsmImmediateState");
            assertEquals(4.0f, ctx.lineState.getWidth(), 1e-6f,
                    "valid hint line width reaches the GLSM cache");
            assertEquals(5.25f, immediate.pointSize(), 1e-6f,
                    "valid hint point size reaches GlsmImmediateState");
            assertEquals(5.25f, ctx.pointState.getSize(), 1e-6f,
                    "valid hint point size reaches the GLSM cache");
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
    void hintViewportNegativesRecordInvalidValueAndLeaveGlsmTrackerAndCaptureUnchanged() {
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
            DirectGlExecutor.EXECUTOR.getError();
            FacetGllessHint.glViewport(10, 20, 640, 480);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx));
            assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport));
            assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport());

            FacetGllessHint.glViewport(0, 0, -1, 480);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint negative viewport width records GL_INVALID_VALUE");
            assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx),
                    "hint negative viewport leaves the GLSM cache unchanged");
            assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport),
                    "hint negative viewport leaves the capture rectangle unchanged");
            assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport(),
                    "hint negative viewport leaves the tracker viewport unchanged");

            FacetGllessHint.glViewport(0, 0, 640, -1);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint negative viewport height records GL_INVALID_VALUE");
            assertArrayEquals(new int[] {10, 20, 640, 480}, glsmViewportOf(ctx));
            assertArrayEquals(new int[] {10, 20, 640, 480}, viewportOf(viewport));
            assertArrayEquals(new int[] {10, 20, 640, 480}, trackerViewport());

            FacetGllessHint.glViewport(1, 2, 300, 200);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a valid hint viewport records no error");
            assertArrayEquals(new int[] {1, 2, 300, 200}, glsmViewportOf(ctx),
                    "a valid hint viewport updates the GLSM cache");
            assertArrayEquals(new int[] {1, 2, 300, 200}, viewportOf(viewport),
                    "a valid hint viewport updates the capture rectangle");
            assertArrayEquals(new int[] {1, 2, 300, 200}, trackerViewport(),
                    "a valid hint viewport updates the tracker");
        } finally {
            ctx.viewportState.setViewPort(savedGlsm[0], savedGlsm[1], savedGlsm[2], savedGlsm[3]);
            if (savedCaptureSeen) {
                viewport.set(savedCapture[0], savedCapture[1], savedCapture[2], savedCapture[3]);
            } else {
                viewport.initialize(savedCapture[0], savedCapture[1], savedCapture[2], savedCapture[3]);
            }
            DirectGlExecutor.EXECUTOR.viewport(savedTracker[0], savedTracker[1], savedTracker[2], savedTracker[3]);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void hintIndexedViewportAndScissorRefusalsRecordInvalidValueWithoutMovingSeats() {
        FramebufferViewportState viewport = FramebufferViewportState.current();
        NativeRasterState raster = NativeRasterState.current();
        int[] savedCapture = viewportOf(viewport);
        boolean savedCaptureSeen = viewport.seen();
        int[] savedBox = raster.scissorBox();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        Thread savedHolder = GLStateManager.getDrawableGLHolder();
        try {
            GLStateManager.setDrawableGLHolder(Thread.currentThread());
            GLStateManager.BYPASS_CACHE = false;
            DirectGlExecutor.EXECUTOR.getError();
            FacetGllessHint.glViewportIndexed(0, 10f, 20f, 800f, 600f);
            FacetGllessHint.glScissorIndexed(0, 1, 2, 300, 400);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            int[] baselineViewport = viewportOf(viewport);
            int[] baselineBox = raster.scissorBox().clone();
            long baselineCalls = raster.scissorCallCount();

            FacetGllessHint.glViewportIndexed(0, 0f, 0f, -640f, 480f);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint negative indexed viewport records GL_INVALID_VALUE");
            assertArrayEquals(baselineViewport, viewportOf(viewport),
                    "hint refused indexed viewport leaves the scalar capture seat unchanged");

            FacetGllessHint.glScissorIndexed(0, 9, 9, -300, 400);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint negative indexed scissor records GL_INVALID_VALUE");
            assertEquals(baselineCalls, raster.scissorCallCount(),
                    "hint refused indexed scissor is not counted");
            assertArrayEquals(baselineBox, raster.scissorBox(),
                    "hint refused indexed scissor leaves the scalar box unchanged");
        } finally {
            if (savedCaptureSeen) {
                viewport.set(savedCapture[0], savedCapture[1], savedCapture[2], savedCapture[3]);
            } else {
                viewport.initialize(savedCapture[0], savedCapture[1], savedCapture[2], savedCapture[3]);
            }
            int[] box = savedBox != null ? savedBox : new int[] {0, 0, 1280, 720};
            raster.scissor(box[0], box[1], box[2], box[3]);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
