package org.soutalab.facet.glcompat.recording;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBlend;
import org.soutalab.facet.glcompat.GLSMEnable;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Production-entry display-list contract for the indexed state setters: the raw capture
 * dispatch (and the transformer's hint route through the same helpers) records
 * {@code glEnablei}/{@code glDisablei}, {@code glBlendFuncSeparatei} and
 * {@code glColorMaski} into a compiling list without executing them, and replay applies
 * the recorded indexed commands to every live seat. Indexed buffer-0 writes mirror the
 * Lane 2 ledgers only when they actually execute; buffers above 0 never move them.
 */
class IndexedStateCaptureDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_TRUE = 1;
    private static final int GL_FALSE = 0;
    private static final int GL_ONE = 1;
    private static final int GL_ZERO = 0;
    private static final int GL_SRC_ALPHA = 0x0302;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int GL_BLEND_SRC_RGB = 0x80C9;
    private static final int GL_BLEND_DST_RGB = 0x80C8;
    private static final int GL_BLEND_SRC_ALPHA = 0x80CB;
    private static final int GL_BLEND_DST_ALPHA = 0x80CA;

    // Ids no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780220;
    private static final int SECOND_LIST_ID = 780221;

    @BeforeEach
    void setUp() throws Exception {
        // The frame owner attaches Lane 2's own register (VulkanBackendAdapter): the
        // dispatcher's Lane 3 exchange syncs that shared register with the converter and
        // the single table. A private, unsynchronised register would seed the executor
        // from stale defaults on the first dispatch and make a GL_COMPILE recording look
        // executed; the exit adoption would also read the mirror's register, not it.
        Lane2StateMirror.current().reset();
        DirectGlDispatcher.attachRegister(Lane2StateMirror.current().register());
        installEntry();
    }

    @AfterEach
    void tearDown() throws Exception {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        uninstallEntry();
        DirectGlDispatcher.attachRegister(null);
        Lane2StateMirror.current().reset();
    }

    @Test
    void capturedIndexedEnableIsCompiledNotExecutedAndAppliesOnCall() throws Exception {
        try {
            // Scalar blend starts enabled so a compile-time glDisablei(GL_BLEND, 0)
            // would visibly flip the scalar seats: #6886 broadcasts this scalar state
            // to every unexceptional indexed slot at each excursion entry.
            resetProductionTracker();
            GLSMEnable.glDisable(GL_BLEND);
            GLSMEnable.glEnable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, true);
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0), "premise: index 0 starts enabled");
            assertTrue(NativeRasterState.current().blendEnabled(), "premise: scalar blend seat starts enabled");
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0), "premise: executor index 0 starts enabled");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                call("glDisablei", GL_BLEND, 0);
            } finally {
                DisplayListManager.glEndList();
            }

            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0),
                    "compile must not execute captured glDisablei(GL_BLEND, 0)");
            assertTrue(NativeRasterState.current().blendEnabled(),
                    "compile must not move the scalar blend seat");
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0),
                    "compile must not execute the executor disable");

            DisplayListManager.glCallList(LIST_ID);

            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0));
            assertFalse(NativeRasterState.current().blendEnabled(),
                    "replay of the index-0 disable must move the scalar blend seat");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 0));

            // Scalar blend starts disabled so a compile-time glEnablei(GL_BLEND, 2)
            // would visibly flip the broadcast index-2 slot: it must stay false at
            // compile time, and replay must enable index 2 without moving scalar seats.
            resetProductionTracker();
            GLSMEnable.glDisable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, false);
            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0), "premise: index 0 starts disabled");
            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 2), "premise: index 2 starts disabled");
            assertFalse(NativeRasterState.current().blendEnabled(), "premise: scalar blend seat starts disabled");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 0), "premise: executor index 0 starts disabled");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 2), "premise: executor index 2 starts disabled");

            DisplayListManager.glNewList(SECOND_LIST_ID, GL_COMPILE);
            try {
                call("glEnablei", GL_BLEND, 2);
            } finally {
                DisplayListManager.glEndList();
            }

            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0),
                    "compile must not move the scalar index-0 enable");
            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 2),
                    "compile must not execute captured glEnablei(GL_BLEND, 2)");
            assertFalse(NativeRasterState.current().blendEnabled(),
                    "compile must not move the scalar blend seat");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 0),
                    "compile must not move the scalar executor enable");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 2),
                    "compile must not execute the executor enable");

            DisplayListManager.glCallList(SECOND_LIST_ID);

            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0));
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 2));
            assertFalse(NativeRasterState.current().blendEnabled(),
                    "replay of the index-2 enable must not move the scalar blend seat");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 0));
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 2));
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.glDeleteLists(SECOND_LIST_ID, 1);
            GLSMEnable.glDisable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, true);
            resetProductionTracker();
        }
    }

    @Test
    void capturedIndexedBlendFuncIsCompiledNotExecutedAndAppliesOnCall() throws Exception {
        try {
            resetProductionTracker();
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            GLContextState ctx = GLStateManager.ctx();
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    trackerBlendFunc(0), "premise: buffer 0 starts at the unindexed factors");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    trackerBlendFunc(2), "premise: buffer 2 follows buffer 0");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                call("glBlendFuncSeparatei", 0, GL_ONE, GL_ZERO, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                call("glBlendFuncSeparatei", 2, GL_ZERO, GL_ONE, GL_ZERO, GL_ONE);
            } finally {
                DisplayListManager.glEndList();
            }

            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcRgb(),
                    "compile must not execute captured glBlendFuncSeparatei(0, ...)");
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, ctx.blendState.getDstRgb(),
                    "compile must not execute captured glBlendFuncSeparatei(0, ...)");
            assertEquals(GL_ONE, ctx.blendState.getSrcAlpha(),
                    "compile must not execute captured glBlendFuncSeparatei(0, ...)");
            assertEquals(GL_ZERO, ctx.blendState.getDstAlpha(),
                    "compile must not execute captured glBlendFuncSeparatei(0, ...)");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    trackerBlendFunc(0), "compile must not move buffer 0's indexed factors");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    trackerBlendFunc(2), "compile must not move buffer 2's indexed factors");
            assertEquals(GL_SRC_ALPHA, NativeRasterState.current().blendSrcRgb(),
                    "compile must not mirror buffer 0's indexed factors into the native raster seat");
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, NativeRasterState.current().blendDstRgb(),
                    "compile must not mirror buffer 0's indexed factors into the native raster seat");
            assertEquals(GL_SRC_ALPHA, RenderStateTable.current().blendSrcRgb(),
                    "compile must not mirror buffer 0's indexed factors into the single table");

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
            assertEquals(GL_ONE, NativeRasterState.current().blendSrcRgb(),
                    "replay of the buffer-0 write must mirror into the native raster seat");
            assertEquals(GL_ZERO, NativeRasterState.current().blendDstRgb(),
                    "replay of the buffer-0 write must mirror into the native raster seat");
            assertEquals(GL_ONE, RenderStateTable.current().blendSrcRgb(),
                    "replay of the buffer-0 write must mirror into the single table");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            resetProductionTracker();
        }
    }

    @Test
    void capturedIndexedColorMaskIsCompiledNotExecutedAndAppliesOnCall() throws Exception {
        try {
            resetProductionTracker();
            resetColorMaskLedgers();
            GLSMBlend.glColorMask(true, true, true, true);
            GLContextState ctx = GLStateManager.ctx();
            assertEquals(0b1111, trackerColorMask(0), "premise: buffer 0 starts fully writable");
            assertEquals(0b1111, trackerColorMask(2), "premise: buffer 2 starts fully writable");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                call("glColorMaski", 0, GL_FALSE, GL_TRUE, GL_FALSE, GL_TRUE);
                call("glColorMaski", 2, GL_TRUE, GL_FALSE, GL_FALSE, GL_FALSE);
            } finally {
                DisplayListManager.glEndList();
            }

            assertTrue(ctx.colorMask.red && ctx.colorMask.green
                            && ctx.colorMask.blue && ctx.colorMask.alpha,
                    "compile must not execute captured glColorMaski(0, ...)");
            assertEquals(0b1111, trackerColorMask(0), "compile must not move buffer 0's mask");
            assertEquals(0b1111, trackerColorMask(2), "compile must not move buffer 2's mask");
            assertEquals(0b1111, NativeRasterState.current().colorMask(),
                    "compile must not mirror buffer 0's mask into the native raster seat");
            assertEquals(0b1111, RenderStateTable.current().colorWriteMask(),
                    "compile must not mirror buffer 0's mask into the single table");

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
                    "replay must mirror buffer 0's mask into the native raster seat");
            assertEquals(0b1010, RenderStateTable.current().colorWriteMask(),
                    "replay must mirror buffer 0's mask into the single table");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            GLSMBlend.glColorMask(true, true, true, true);
            resetColorMaskLedgers();
            resetProductionTracker();
        }
    }

    @Test
    void capturedCompileAndExecuteRecordsAndExecutesImmediately() throws Exception {
        try {
            resetProductionTracker();
            resetColorMaskLedgers();
            GLSMEnable.glDisable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, false);
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            GLSMBlend.glColorMask(true, true, true, true);

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            try {
                call("glBlendFuncSeparatei", 0, GL_ONE, GL_ZERO, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                call("glColorMaski", 0, GL_FALSE, GL_TRUE, GL_FALSE, GL_TRUE);
                call("glEnablei", GL_BLEND, 0);
            } finally {
                DisplayListManager.glEndList();
            }

            GLContextState ctx = GLStateManager.ctx();
            assertEquals(GL_ONE, ctx.blendState.getSrcRgb(),
                    "GL_COMPILE_AND_EXECUTE must execute buffer 0's indexed factors");
            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcAlpha(),
                    "GL_COMPILE_AND_EXECUTE must execute buffer 0's indexed alpha factor");
            assertEquals(GL_ONE, NativeRasterState.current().blendSrcRgb(),
                    "GL_COMPILE_AND_EXECUTE must mirror the executed buffer-0 factors");
            assertEquals(GL_ONE, RenderStateTable.current().blendSrcRgb(),
                    "GL_COMPILE_AND_EXECUTE must mirror the executed buffer-0 factors");
            assertFalse(ctx.colorMask.red);
            assertTrue(ctx.colorMask.green);
            assertEquals(0b1010, NativeRasterState.current().colorMask(),
                    "GL_COMPILE_AND_EXECUTE must mirror the executed index-0 mask");
            assertEquals(0b1010, RenderStateTable.current().colorWriteMask(),
                    "GL_COMPILE_AND_EXECUTE must mirror the executed index-0 mask");
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0),
                    "GL_COMPILE_AND_EXECUTE must execute the indexed enable");
            assertTrue(NativeRasterState.current().blendEnabled(),
                    "GL_COMPILE_AND_EXECUTE must mirror the executed index-0 enable");
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0),
                    "GL_COMPILE_AND_EXECUTE must execute the indexed enable on the executor");

            // Reset the live seats and replay the list built under COMPILE_AND_EXECUTE:
            // the commands must have been recorded as well as executed.
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            GLSMBlend.glColorMask(true, true, true, true);
            resetColorMaskLedgers();
            GLSMEnable.glDisable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, false);
            resetProductionTracker();

            DisplayListManager.glCallList(LIST_ID);

            assertEquals(GL_ONE, ctx.blendState.getSrcRgb(), "the recorded indexed factors must replay");
            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcAlpha(), "the recorded indexed factors must replay");
            assertEquals(GL_ONE, NativeRasterState.current().blendSrcRgb(),
                    "the recorded indexed factors must mirror on replay");
            assertFalse(ctx.colorMask.red);
            assertTrue(ctx.colorMask.green);
            assertEquals(0b1010, NativeRasterState.current().colorMask(),
                    "the recorded indexed mask must mirror on replay");
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0),
                    "the recorded indexed enable must replay");
            assertTrue(NativeRasterState.current().blendEnabled(),
                    "the recorded indexed enable must mirror on replay");
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0),
                    "the recorded indexed enable must replay on the executor");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            GLSMEnable.glDisable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, true);
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            GLSMBlend.glColorMask(true, true, true, true);
            resetColorMaskLedgers();
            resetProductionTracker();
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

    private static void resetColorMaskLedgers() {
        RenderStateTable.current().setColorMask(true, true, true, true);
        NativeRasterState.current().colorMask(0b1111);
    }

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    private static void call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
