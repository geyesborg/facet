package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

/**
 * Issue #1822 (GL compat silent divergence): glPopAttrib(GL_COLOR_BUFFER_BIT) resets every
 * draw buffer's blend function, blend equation and colour mask to the values saved at
 * the push. The GLSM stack saves only the unindexed (buffer 0) value, and the restore re-issued the equation
 * and mask only when that cached value moved, so an indexed write for a buffer above 0
 * inside the push/pop survived the pop in the executor's per-buffer records.
 *
 * <p>An indexed write made before the push is part of the state the push saved, so a pop
 * with nothing inside must leave it in place rather than broadcast the cached value over it.
 *
 * <p>Drives the raw capture route (dispatch -> GLSM -> attrib stack -> executor -> tracker)
 * and judges by the production executor's tracked per-buffer state.
 */
final class DirectGlIndexedStateAttribPopContractTest {

    private static final int GL_COLOR_BUFFER_BIT = 0x4000;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int MAX = 0x8008;
    private static final int GL_TRUE = 1;
    private static final int GL_FALSE = 0;
    private static final int GL_ZERO = 0;
    private static final int GL_ONE = 1;
    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;

    @Test
    void popAttribUndoesAnIndexedBlendEquationWrittenInsideThePush() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        boolean pushed = false;
        try {
            call("glBlendEquation", FUNC_ADD);
            call("glPushAttrib", GL_COLOR_BUFFER_BIT);
            pushed = true;
            call("glBlendEquationSeparatei", 2, MAX, FUNC_SUBTRACT);
            assertArrayEquals(new int[]{MAX, FUNC_SUBTRACT}, tracker().blendEquationForBuffer(2),
                    "the indexed equations are recorded");
            pushed = false;
            call("glPopAttrib");
            assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker().blendEquationForBuffer(2),
                    "glPopAttrib must reset buffer 2 to the equations saved at the push");
        } finally {
            if (pushed) call("glPopAttrib");
            call("glBlendEquation", FUNC_ADD);
            // Direct broadcast so a failing run cannot leak a per-buffer record.
            tracker().blendEquation(FUNC_ADD);
            uninstallEntry();
        }
    }

    @Test
    void popAttribUndoesAnIndexedColorMaskWrittenInsideThePush() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        boolean pushed = false;
        try {
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            call("glPushAttrib", GL_COLOR_BUFFER_BIT);
            pushed = true;
            call("glColorMaski", 2, GL_FALSE, GL_TRUE, GL_FALSE, GL_FALSE);
            assertEquals(0b0010, tracker().colorMaskForBuffer(2), "the indexed mask is recorded");
            pushed = false;
            call("glPopAttrib");
            assertEquals(0b1111, tracker().colorMaskForBuffer(2),
                    "glPopAttrib must reset buffer 2 to the mask saved at the push");
        } finally {
            if (pushed) call("glPopAttrib");
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            // Direct broadcast so a failing run cannot leak a per-buffer record.
            tracker().colorMask(true, true, true, true);
            uninstallEntry();
        }
    }

    @Test
    void popAttribKeepsIndexedStateWrittenBeforeThePush() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        boolean pushed = false;
        try {
            call("glBlendEquation", FUNC_ADD);
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            call("glBlendEquationSeparatei", 2, MAX, FUNC_SUBTRACT);
            call("glColorMaski", 2, GL_FALSE, GL_TRUE, GL_FALSE, GL_FALSE);

            // Nothing inside: the pop restores exactly what the push saved.
            call("glPushAttrib", GL_COLOR_BUFFER_BIT);
            call("glPopAttrib");
            assertArrayEquals(new int[]{MAX, FUNC_SUBTRACT}, tracker().blendEquationForBuffer(2),
                    "the push saved buffer 2's indexed equations; the pop must not overwrite them");
            assertEquals(0b0010, tracker().colorMaskForBuffer(2),
                    "the push saved buffer 2's indexed mask; the pop must not overwrite it");

            // The cache is still stale after the pop: a matching unindexed set still broadcasts.
            call("glBlendEquation", FUNC_ADD);
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker().blendEquationForBuffer(2));
            assertEquals(0b1111, tracker().colorMaskForBuffer(2));
        } finally {
            if (pushed) call("glPopAttrib");
            call("glBlendEquation", FUNC_ADD);
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            tracker().blendEquation(FUNC_ADD);
            tracker().colorMask(true, true, true, true);
            uninstallEntry();
        }
    }

    @Test
    void popAttribUndoesAnIndexedBlendFuncWrittenInsideThePush() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        boolean pushed = false;
        try {
            call("glBlendFunc", GL_ONE, GL_ZERO);
            call("glPushAttrib", GL_COLOR_BUFFER_BIT);
            pushed = true;
            call("glBlendFuncSeparatei", 2, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            assertArrayEquals(new int[]{SRC_ALPHA, ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    tracker().blendFuncForBuffer(2), "the indexed factors are recorded");
            pushed = false;
            call("glPopAttrib");
            assertArrayEquals(new int[]{GL_ONE, GL_ZERO, GL_ONE, GL_ZERO},
                    tracker().blendFuncForBuffer(2),
                    "glPopAttrib must reset buffer 2 to the factors saved at the push");
        } finally {
            if (pushed) call("glPopAttrib");
            call("glBlendFunc", GL_ONE, GL_ZERO);
            // Direct broadcast so a failing run cannot leak a per-buffer record.
            tracker().blendFuncSeparate(GL_ONE, GL_ZERO, GL_ONE, GL_ZERO);
            uninstallEntry();
        }
    }

    @Test
    void popAttribKeepsIndexedBlendFuncWrittenBeforeThePush() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        boolean pushed = false;
        try {
            call("glBlendFunc", GL_ONE, GL_ZERO);
            call("glBlendFuncSeparatei", 2, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);

            // Nothing inside: the pop restores exactly what the push saved.
            call("glPushAttrib", GL_COLOR_BUFFER_BIT);
            call("glPopAttrib");
            assertArrayEquals(new int[]{SRC_ALPHA, ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    tracker().blendFuncForBuffer(2),
                    "the push saved buffer 2's indexed factors; the pop must not overwrite them");

            // The cache is still stale after the pop: a matching unindexed set still broadcasts.
            call("glBlendFunc", GL_ONE, GL_ZERO);
            assertArrayEquals(new int[]{GL_ONE, GL_ZERO, GL_ONE, GL_ZERO},
                    tracker().blendFuncForBuffer(2));
        } finally {
            if (pushed) call("glPopAttrib");
            call("glBlendFunc", GL_ONE, GL_ZERO);
            tracker().blendFuncSeparate(GL_ONE, GL_ZERO, GL_ONE, GL_ZERO);
            uninstallEntry();
        }
    }

    /** The production executor's tracker - the state the sink's per-attachment form reads. */
    private static DirectGlStateTracker tracker() throws Exception {
        Field runtime = DirectGlExecutor.class.getDeclaredField("runtime");
        runtime.setAccessible(true);
        return ((DirectGlRuntime) runtime.get(DirectGlExecutor.EXECUTOR)).stateTracker;
    }

    // Same reflection harness as DirectGlIndexedStateCacheContractTest.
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
