package org.soutalab.celtium.glcompat.backend;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.celtium.vulkan.FramebufferViewportState;
import org.soutalab.celtium.vulkan.GlsmImmediateState;
import org.soutalab.celtium.vulkan.NativeRasterState;
import org.soutalab.celtium.vulkan.lane2.Lane2StateMirror;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The seam census C-7 contract: the fixed-function groups the {@code RenderStateKey}
 * cannot carry - blend factors and equations, the depth function, the viewport, the
 * scissor rectangle, the line width - are written by the raw-GL routes to the
 * household holders ({@code NativeRasterState}, the funnel's immediate state,
 * {@code FramebufferViewportState}, {@code GlsmImmediateState}) and never reached
 * this tracker, so a converter draw after a mod assembled its state through raw
 * GL11 read whatever the GLSM face last left here, usually the defaults. The
 * register exchange now carries them across the same bridge as the matrices: the
 * entry sync seeds the tracker from the household (the single ledger), and the
 * exit sync writes the excursion's outcome back.
 */
class ExtendedStateExchangeContractTest {

    // GL constants, as the values the game-facing routes carry.
    private static final int GL_DST_ALPHA = 772;
    private static final int GL_ONE_MINUS_DST_ALPHA = 773;
    private static final int GL_DST_COLOR = 774;
    private static final int GL_ONE_MINUS_DST_COLOR = 775;
    private static final int GL_SRC_COLOR = 768;
    private static final int GL_ONE_MINUS_SRC_COLOR = 769;
    private static final int GL_FUNC_SUBTRACT = 0x800A;
    private static final int GL_FUNC_REVERSE_SUBTRACT = 0x800B;
    private static final int GL_LESS = 0x0201;
    private static final int GL_GREATER = 0x0204;
    private static final int GL_GEQUAL = 0x0206;

    private Lane2StateMirror mirror;
    private int[] savedBlend;
    private int[] savedEquations;
    private int[] savedScissorBox;
    private int savedDepthFunc;
    private int[] savedViewport;
    private float savedLineWidth;

    @BeforeEach
    void snapshotHousehold() {
        NativeRasterState raster = NativeRasterState.current();
        // Clear any flush hook a neighbouring test left on the shared ledger.
        raster.beforeChange(null);
        this.mirror = Lane2StateMirror.current();
        this.mirror.reset();
        this.savedBlend = new int[] {raster.blendSrcRgb(), raster.blendDstRgb(),
                raster.blendSrcAlpha(), raster.blendDstAlpha()};
        this.savedEquations = new int[] {raster.blendEquationRgb(), raster.blendEquationAlpha()};
        int[] box = raster.scissorBox();
        this.savedScissorBox = box == null ? null : box.clone();
        this.mirror.immediate().depthFunc(GL_LESS);
        this.savedDepthFunc = GL_LESS;
        FramebufferViewportState viewport = FramebufferViewportState.current();
        this.savedViewport = new int[] {viewport.x(), viewport.y(), viewport.width(), viewport.height()};
        this.savedLineWidth = GlsmImmediateState.current().lineWidth();
    }

    @AfterEach
    void restoreHousehold() {
        NativeRasterState raster = NativeRasterState.current();
        raster.blendFunc(this.savedBlend[0], this.savedBlend[1], this.savedBlend[2], this.savedBlend[3]);
        raster.blendEquation(this.savedEquations[0], this.savedEquations[1]);
        // The scissor's called flag cannot be un-set; restoring the initial
        // placeholder rectangle is the closest return when no test had set one.
        int[] box = this.savedScissorBox != null ? this.savedScissorBox : new int[] {0, 0, 1280, 720};
        raster.scissor(box[0], box[1], box[2], box[3]);
        this.mirror.immediate().depthFunc(this.savedDepthFunc);
        // The viewport's seen flag likewise cannot be un-set; the raw rectangle is restored.
        FramebufferViewportState.current().set(
                this.savedViewport[0], this.savedViewport[1], this.savedViewport[2], this.savedViewport[3]);
        GlsmImmediateState.current().lineWidth(this.savedLineWidth);
        this.mirror.reset();
    }

    @Test
    void syncFromRegisterSeedsTheExtendedStateFromTheHousehold() {
        NativeRasterState raster = NativeRasterState.current();
        raster.blendFunc(GL_DST_ALPHA, GL_ONE_MINUS_DST_ALPHA, GL_DST_COLOR, GL_ONE_MINUS_DST_COLOR);
        raster.blendEquation(GL_FUNC_SUBTRACT, GL_FUNC_REVERSE_SUBTRACT);
        raster.scissor(5, 6, 70, 80);
        this.mirror.immediate().depthFunc(GL_GREATER);
        FramebufferViewportState.current().set(10, 20, 640, 480);
        GlsmImmediateState.current().lineWidth(2.5f);

        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.stateTracker.syncFromRegister(this.mirror.register());

        assertEquals(GL_DST_ALPHA, runtime.stateTracker.blendSrcRgb);
        assertEquals(GL_ONE_MINUS_DST_ALPHA, runtime.stateTracker.blendDstRgb);
        assertEquals(GL_DST_COLOR, runtime.stateTracker.blendSrcAlpha);
        assertEquals(GL_ONE_MINUS_DST_COLOR, runtime.stateTracker.blendDstAlpha);
        assertEquals(GL_FUNC_SUBTRACT, runtime.stateTracker.blendEquationRgb);
        assertEquals(GL_FUNC_REVERSE_SUBTRACT, runtime.stateTracker.blendEquationAlpha);
        assertEquals(GL_GREATER, runtime.stateTracker.depthFunc);
        assertArrayEquals(new int[] {10, 20, 640, 480}, runtime.stateTracker.viewport);
        assertArrayEquals(new int[] {5, 6, 70, 80}, runtime.stateTracker.scissor);
        assertEquals(2.5f, runtime.stateTracker.lineWidth);
    }

    @Test
    void syncToRegisterWritesTheExcursionOutcomeBackToTheHousehold() {
        NativeRasterState raster = NativeRasterState.current();
        raster.scissor(5, 6, 70, 80);
        FramebufferViewportState.current().set(10, 20, 640, 480);

        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlStateTracker tracker = runtime.stateTracker;
        tracker.syncFromRegister(this.mirror.register());
        // The excursion moves the extended state through the GLSM face.
        tracker.blendFuncSeparate(1, 0, GL_ONE_MINUS_SRC_COLOR, GL_SRC_COLOR);
        tracker.blendEquation(GL_FUNC_SUBTRACT);
        tracker.depthFunc(GL_GEQUAL);
        tracker.viewport(1, 2, 300, 200);
        tracker.scissor(9, 9, 90, 90);
        tracker.lineWidth(3.5f);
        tracker.syncToRegister(this.mirror.register());

        assertEquals(1, raster.blendSrcRgb());
        assertEquals(0, raster.blendDstRgb());
        assertEquals(GL_ONE_MINUS_SRC_COLOR, raster.blendSrcAlpha());
        assertEquals(GL_SRC_COLOR, raster.blendDstAlpha());
        assertEquals(GL_FUNC_SUBTRACT, raster.blendEquationRgb());
        assertEquals(GL_FUNC_SUBTRACT, raster.blendEquationAlpha());
        assertEquals(GL_GEQUAL, this.mirror.immediate().depthFunc());
        FramebufferViewportState viewport = FramebufferViewportState.current();
        assertArrayEquals(new int[] {1, 2, 300, 200},
                new int[] {viewport.x(), viewport.y(), viewport.width(), viewport.height()});
        assertArrayEquals(new int[] {9, 9, 90, 90}, raster.scissorBox());
        assertEquals(3.5f, GlsmImmediateState.current().lineWidth());
    }

    @Test
    void anUnseededSyncToRegisterInventsNeitherScissorNorViewport() {
        NativeRasterState raster = NativeRasterState.current();
        int[] boxBefore = raster.scissorBox();
        FramebufferViewportState viewport = FramebufferViewportState.current();
        int[] viewportBefore = new int[] {viewport.x(), viewport.y(), viewport.width(), viewport.height()};
        boolean seenBefore = viewport.seen();

        // A fresh tracker was never seeded and never guest-set: its all-zero
        // rectangles mean "never set" and must not land in the household ledgers.
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.stateTracker.syncToRegister(this.mirror.register());

        assertArrayEquals(boxBefore, raster.scissorBox());
        assertArrayEquals(viewportBefore,
                new int[] {viewport.x(), viewport.y(), viewport.width(), viewport.height()});
        assertEquals(seenBefore, viewport.seen());
    }
}
