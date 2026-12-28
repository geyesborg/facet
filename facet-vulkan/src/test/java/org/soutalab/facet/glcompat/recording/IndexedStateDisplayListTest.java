package org.soutalab.facet.glcompat.recording;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBlend;
import org.soutalab.facet.glcompat.GLSMEnable;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;

/**
 * Display-list behavior for the indexed state setters (issue #6877):
 * {@code glEnablei}/{@code glDisablei}, {@code glBlendFuncSeparatei} and
 * {@code glColorMaski}. The unindexed forms record, but the indexed ones fell
 * through to the executor while a list was compiling: they executed at compile
 * time (mutating live state) and were missing at playback. The contract:
 * inside GL_COMPILE each call is recorded and live state is left untouched;
 * at glCallList the recorded indexed state lands on every seat.
 */
class IndexedStateDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_ONE = 1;
    private static final int GL_ZERO = 0;
    private static final int GL_SRC_ALPHA = 0x0302;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int GL_BLEND_SRC_RGB = 0x80C9;
    private static final int GL_BLEND_DST_RGB = 0x80C8;
    private static final int GL_BLEND_SRC_ALPHA = 0x80CB;
    private static final int GL_BLEND_DST_ALPHA = 0x80CA;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780213;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void serializedFormRoundTrips() {
        CommandRecorder recorder = new CommandRecorder();
        recorder.recordEnablei(GL_BLEND, 2);
        recorder.recordDisablei(GL_BLEND, 3);
        recorder.recordBlendFuncSeparatei(1, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        recorder.recordColorMaski(4, true, false, true, false);
        assertEquals(4, recorder.getCommandCount());

        CommandBuffer out = new CommandBuffer();
        CommandBuffer raw = recorder.getBuffer();
        raw.resetRead();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }
        assertEquals(12 + 12 + 24 + 24, out.size());

        long ptr = out.address();
        assertEquals(GLCommand.ENABLE_I, memGetInt(ptr));
        assertEquals(12, GLCommand.getCommandSize(GLCommand.ENABLE_I, ptr));
        ptr += 12;
        assertEquals(GLCommand.DISABLE_I, memGetInt(ptr));
        assertEquals(12, GLCommand.getCommandSize(GLCommand.DISABLE_I, ptr));
        ptr += 12;
        assertEquals(GLCommand.BLEND_FUNC_SEPARATE_I, memGetInt(ptr));
        assertEquals(24, GLCommand.getCommandSize(GLCommand.BLEND_FUNC_SEPARATE_I, ptr));
        ptr += 24;
        assertEquals(GLCommand.COLOR_MASK_I, memGetInt(ptr));
        assertEquals(24, GLCommand.getCommandSize(GLCommand.COLOR_MASK_I, ptr));
        ptr += 24;
        assertEquals(out.address() + out.size(), ptr, "size walk must end exactly at the buffer end");

        out.resetRead();
        assertEquals(GLCommand.ENABLE_I, out.readInt());
        assertEquals(GL_BLEND, out.readInt());
        assertEquals(2, out.readInt());
        assertEquals(GLCommand.DISABLE_I, out.readInt());
        assertEquals(GL_BLEND, out.readInt());
        assertEquals(3, out.readInt());
        assertEquals(GLCommand.BLEND_FUNC_SEPARATE_I, out.readInt());
        assertEquals(1, out.readInt());
        assertEquals(GL_SRC_ALPHA, out.readInt());
        assertEquals(GL_ONE_MINUS_SRC_ALPHA, out.readInt());
        assertEquals(GL_ONE, out.readInt());
        assertEquals(GL_ZERO, out.readInt());
        assertEquals(GLCommand.COLOR_MASK_I, out.readInt());
        assertEquals(4, out.readInt());
        assertEquals(1, out.readInt());
        assertEquals(0, out.readInt());
        assertEquals(1, out.readInt());
        assertEquals(0, out.readInt());
        assertFalse(out.hasRemaining());

        recorder.free();
        out.free();
    }

    @Test
    void indexedEnableDisableIsCompiledNotExecutedAndAppliesOnCall() throws Exception {
        resetProductionTracker();
        GLSMEnable.glDisable(GL_BLEND);
        GLSMEnable.glEnable(GL_BLEND);
        GLSMEnable.glDisablei(GL_BLEND, 2);
        assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0), "premise: index 0 starts enabled");
        assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 2), "premise: index 2 starts disabled");

        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                assertDoesNotThrow(() -> {
                    GLSMEnable.glDisablei(GL_BLEND, 0);
                    GLSMEnable.glEnablei(GL_BLEND, 2);
                }, "recording indexed enables into a display list must not throw");
            } finally {
                DisplayListManager.glEndList();
            }

            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0),
                    "compile must not execute glDisablei(GL_BLEND, 0)");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 2),
                    "compile must not execute glEnablei(GL_BLEND, 2)");

            DisplayListManager.glCallList(LIST_ID);

            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 0));
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 2));
        } finally {
            GLSMEnable.glDisable(GL_BLEND);
        }
    }

    @Test
    void indexedBlendFuncSeparateIsCompiledNotExecutedAndAppliesOnCall() throws Exception {
        resetProductionTracker();
        GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        GLContextState ctx = GLStateManager.ctx();
        assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                trackerBlendFunc(0), "premise: buffer 0 starts at the unindexed factors");
        assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                trackerBlendFunc(2), "premise: buffer 2 follows buffer 0");

        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                assertDoesNotThrow(() -> {
                    GLSMBlend.glBlendFuncSeparatei(0, GL_ONE, GL_ZERO, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                    GLSMBlend.glBlendFuncSeparatei(2, GL_ZERO, GL_ONE, GL_ZERO, GL_ONE);
                }, "recording indexed blend functions into a display list must not throw");
            } finally {
                DisplayListManager.glEndList();
            }

            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcRgb(),
                    "compile must not execute glBlendFuncSeparatei(0, ...)");
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, ctx.blendState.getDstRgb(),
                    "compile must not execute glBlendFuncSeparatei(0, ...)");
            assertEquals(GL_ONE, ctx.blendState.getSrcAlpha(),
                    "compile must not execute glBlendFuncSeparatei(0, ...)");
            assertEquals(GL_ZERO, ctx.blendState.getDstAlpha(),
                    "compile must not execute glBlendFuncSeparatei(0, ...)");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    trackerBlendFunc(0), "compile must not move buffer 0's indexed factors");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    trackerBlendFunc(2), "compile must not move buffer 2's indexed factors");

            DisplayListManager.glCallList(LIST_ID);

            assertEquals(GL_ONE, ctx.blendState.getSrcRgb());
            assertEquals(GL_ZERO, ctx.blendState.getDstRgb());
            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcAlpha());
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, ctx.blendState.getDstAlpha());
            assertEquals(GL_ONE, DirectGlExecutor.EXECUTOR.getInteger(GL_BLEND_SRC_RGB));
            assertEquals(GL_ZERO, DirectGlExecutor.EXECUTOR.getInteger(GL_BLEND_DST_RGB));
            assertEquals(GL_SRC_ALPHA, DirectGlExecutor.EXECUTOR.getInteger(GL_BLEND_SRC_ALPHA));
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, DirectGlExecutor.EXECUTOR.getInteger(GL_BLEND_DST_ALPHA));
            assertArrayEquals(new int[]{GL_ONE, GL_ZERO, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA},
                    trackerBlendFunc(0), "replay must apply buffer 0's indexed factors");
            assertArrayEquals(new int[]{GL_ZERO, GL_ONE, GL_ZERO, GL_ONE},
                    trackerBlendFunc(2), "replay must apply buffer 2's indexed factors");
        } finally {
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        }
    }

    @Test
    void indexedColorMaskIsCompiledNotExecutedAndAppliesOnCall() throws Exception {
        resetProductionTracker();
        resetColorMaskLedgers();
        GLSMBlend.glColorMask(true, true, true, true);
        GLContextState ctx = GLStateManager.ctx();

        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                assertDoesNotThrow(() -> {
                    GLSMBlend.glColorMaski(0, false, true, false, true);
                    GLSMBlend.glColorMaski(2, true, false, false, false);
                }, "recording indexed colour masks into a display list must not throw");
            } finally {
                DisplayListManager.glEndList();
            }

            assertTrue(ctx.colorMask.red && ctx.colorMask.green
                            && ctx.colorMask.blue && ctx.colorMask.alpha,
                    "compile must not execute glColorMaski(0, ...)");
            assertEquals(0b1111, trackerColorMask(0), "compile must not move buffer 0's mask");
            assertEquals(0b1111, trackerColorMask(2), "compile must not move buffer 2's mask");

            DisplayListManager.glCallList(LIST_ID);

            assertFalse(ctx.colorMask.red);
            assertTrue(ctx.colorMask.green);
            assertFalse(ctx.colorMask.blue);
            assertTrue(ctx.colorMask.alpha);
            assertEquals(0b1010, trackerColorMask(0), "replay must apply buffer 0's indexed mask");
            assertEquals(0b1111, trackerColorMask(1),
                    "buffer 1 must stay pinned to the buffer-0 mask held before the indexed write");
            assertEquals(0b0001, trackerColorMask(2), "replay must apply buffer 2's indexed mask");
            assertEquals(0b1010, NativeRasterState.current().colorMask(),
                    "replay must mirror buffer 0's mask into the raster ledger the capture queries read");
            assertEquals(0b1010, RenderStateTable.current().colorWriteMask(),
                    "replay must mirror buffer 0's mask into the single table");
        } finally {
            GLSMBlend.glColorMask(true, true, true, true);
            resetColorMaskLedgers();
        }
    }

    @Test
    void indexedColorMaskAboveZeroDoesNotBroadcastIntoRasterLedgerOnReplay() throws Exception {
        resetProductionTracker();
        NativeRasterState raster = NativeRasterState.current();
        RenderStateTable table = RenderStateTable.current();
        // Establish the 0b1111 premise on the ledgers directly: glColorMask skips the
        // executor on a GLSM cache hit and so cannot repair stale raster/table state.
        resetColorMaskLedgers();
        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                assertDoesNotThrow(() -> GLSMBlend.glColorMaski(2, true, false, true, false),
                        "recording an indexed colour mask above 0 must not throw");
            } finally {
                DisplayListManager.glEndList();
            }

            assertEquals(0b1111, raster.colorMask(), "compile must not move the raster mask");
            assertEquals(0b1111, table.colorWriteMask(), "compile must not move the single table");

            DisplayListManager.glCallList(LIST_ID);

            assertEquals(0b1111, raster.colorMask(),
                    "replay of a non-zero indexed mask must not broadcast over buffer 0");
            assertEquals(0b1111, table.colorWriteMask(),
                    "replay of a non-zero indexed mask must not broadcast over the single table");
            assertEquals(0b1111, trackerColorMask(0), "buffer 0 must retain its mask");
            assertEquals(0b0101, trackerColorMask(2), "buffer 2 must record its index-only mask");
        } finally {
            resetProductionTracker();
            GLSMBlend.glColorMask(true, true, true, true);
            resetColorMaskLedgers();
        }
    }

    /** The production executor's tracker - the state the sink's per-attachment form reads. */
    private static Object productionTracker() throws Exception {
        Field runtime = DirectGlExecutor.class.getDeclaredField("runtime");
        runtime.setAccessible(true);
        Object runtimeObject = runtime.get(DirectGlExecutor.EXECUTOR);
        Field stateTracker = runtimeObject.getClass().getDeclaredField("stateTracker");
        stateTracker.setAccessible(true);
        return stateTracker.get(runtimeObject);
    }

    private static int trackerColorMask(int index) throws Exception {
        Object tracker = productionTracker();
        Method method = tracker.getClass().getDeclaredMethod("colorMaskForBuffer", int.class);
        method.setAccessible(true);
        return (Integer) method.invoke(tracker, index);
    }

    /** Restores the colour-mask ledgers the executor mirrors to their all-on default. */
    private static void resetColorMaskLedgers() {
        RenderStateTable.current().setColorMask(true, true, true, true);
        NativeRasterState.current().colorMask(0b1111);
    }

    private static int[] trackerBlendFunc(int index) throws Exception {
        Object tracker = productionTracker();
        Method method = tracker.getClass().getDeclaredMethod("blendFuncForBuffer", int.class);
        method.setAccessible(true);
        return (int[]) method.invoke(tracker, index);
    }

    private static void resetProductionTracker() throws Exception {
        Object tracker = productionTracker();
        invokeTracker(tracker, "disable", new Class<?>[]{int.class}, GL_BLEND);
        invokeTracker(tracker, "blendFuncSeparate",
                new Class<?>[]{int.class, int.class, int.class, int.class},
                GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        invokeTracker(tracker, "colorMask",
                new Class<?>[]{boolean.class, boolean.class, boolean.class, boolean.class},
                true, true, true, true);
    }

    private static void invokeTracker(Object tracker, String name, Class<?>[] parameterTypes,
                                      Object... args) throws Exception {
        Method method = tracker.getClass().getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        method.invoke(tracker, args);
    }
}
