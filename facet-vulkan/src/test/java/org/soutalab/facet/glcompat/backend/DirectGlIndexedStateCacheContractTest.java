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
 * Issue #1822 (GL compat silent divergence): an indexed colour-mask or blend-equation
 * write for a draw buffer above 0 is recorded per buffer in the executor's tracker, but
 * the GLSM caches only hold buffer 0's value. A later unindexed glColorMask /
 * glBlendEquation(Separate) whose value matched that cached buffer-0 value was
 * cache-skipped, never reached the executor, and so never broadcast over the per-buffer
 * records - buffers above 0 kept the indexed mask/equation in MRT. The indexed writes
 * must invalidate the cache the way glBlendFuncSeparatei already does for the factors.
 *
 * <p>Drives the raw capture route (dispatch -> GLSM -> executor -> tracker) and judges by
 * the production executor's tracked per-buffer state.
 */
final class DirectGlIndexedStateCacheContractTest {

    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int MAX = 0x8008;
    private static final int GL_TRUE = 1;
    private static final int GL_FALSE = 0;

    @Test
    void unindexedColorMaskMatchingTheCacheStillBroadcastsOverIndexedBuffers() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        try {
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            call("glColorMaski", 2, GL_FALSE, GL_TRUE, GL_FALSE, GL_FALSE);
            assertEquals(0b0010, tracker().colorMaskForBuffer(2), "the indexed mask is recorded");
            // A buffer-0-only write is not a broadcast and must not consume the invalidation.
            call("glColorMaski", 0, GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            assertEquals(0b0010, tracker().colorMaskForBuffer(2));

            // Same value as the cached buffer-0 mask: GL still sets every draw buffer.
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            assertEquals(0b1111, tracker().colorMaskForBuffer(2),
                    "the unindexed glColorMask must end buffer 2's indexed mask");
        } finally {
            call("glColorMask", GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            // Direct broadcast so a failing run cannot leak a per-buffer record.
            tracker().colorMask(true, true, true, true);
            uninstallEntry();
        }
    }

    @Test
    void unindexedBlendEquationMatchingTheCacheStillBroadcastsOverIndexedBuffers() throws Exception {
        assertTrue(GLStateManager.isCachingEnabled(), "the GLSM cache must be live for this contract");
        installEntry();
        try {
            call("glBlendEquation", FUNC_ADD);
            call("glBlendEquationSeparatei", 2, MAX, FUNC_SUBTRACT);
            call("glBlendEquationi", 3, MAX);
            assertArrayEquals(new int[]{MAX, FUNC_SUBTRACT}, tracker().blendEquationForBuffer(2),
                    "the indexed equations are recorded");
            assertArrayEquals(new int[]{MAX, MAX}, tracker().blendEquationForBuffer(3));

            // Same pair as the cached buffer-0 equations: GL still sets every draw buffer.
            call("glBlendEquationSeparate", FUNC_ADD, FUNC_ADD);
            assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker().blendEquationForBuffer(2),
                    "the unindexed glBlendEquationSeparate must end buffer 2's indexed equations");
            assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker().blendEquationForBuffer(3),
                    "the unindexed glBlendEquationSeparate must end buffer 3's indexed equations");

            // And again through glBlendEquation after a fresh indexed write.
            call("glBlendEquationi", 1, FUNC_SUBTRACT);
            call("glBlendEquation", FUNC_ADD);
            assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker().blendEquationForBuffer(1),
                    "the unindexed glBlendEquation must end buffer 1's indexed equations");
        } finally {
            call("glBlendEquation", FUNC_ADD);
            // Direct broadcast so a failing run cannot leak a per-buffer record.
            tracker().blendEquation(FUNC_ADD);
            uninstallEntry();
        }
    }

    /** The production executor's tracker - the state the sink's per-attachment form reads. */
    private static DirectGlStateTracker tracker() throws Exception {
        Field runtime = DirectGlExecutor.class.getDeclaredField("runtime");
        runtime.setAccessible(true);
        return ((DirectGlRuntime) runtime.get(DirectGlExecutor.EXECUTOR)).stateTracker;
    }

    // Same reflection harness as DirectGlBlendColorContractTest / GenSeatFormContractTest.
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
