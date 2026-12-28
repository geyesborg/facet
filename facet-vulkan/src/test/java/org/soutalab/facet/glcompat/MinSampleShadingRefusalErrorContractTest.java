package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.GlsmIndexedRasterState;

/**
 * {@code glMinSampleShading} clamps its rate into [0,1] in GL rather than
 * erroring, so an infinite rate clamps to the nearer end like
 * {@code glSampleCoverage}. NaN cannot be clamped into order, so the whole
 * call is refused with {@code GL_INVALID_VALUE}: neither the GLSM record
 * the {@code GL_MIN_SAMPLE_SHADING_VALUE} query answers from nor the
 * indexed record moves, and the batch-state generation does not bump.
 * The GLSM seat is the one authority and writes both records together;
 * the capture route used to write only the indexed record (so the query
 * answered the stale GLSM value) and every route refused a non-finite
 * rate silently, before display-list recording, so {@code glGetError}
 * reported {@code GL_NO_ERROR} and a compiled NaN never errored on
 * replay. Display-list recording now comes first: compile-only records
 * silently and the refusal (or the clamp) lands on replay.
 */
final class MinSampleShadingRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_MIN_SAMPLE_SHADING_VALUE = 0x8C37;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 791207;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final float savedValue = GLStateManager.ctx().minSampleShadingValue;
    private final float savedIndexedValue = GlsmIndexedRasterState.current().minSampleShading();
    private final int savedGeneration = GLStateManager.ctx().batchStateGeneration;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        // Restore both records exactly as found, without going through the
        // seat; a successful call bumps the batch generation, so restore
        // that too. The indexed record's version has no restore seat and
        // only ever moves forward, as in the sibling tests.
        GLStateManager.ctx().minSampleShadingValue = savedValue;
        GlsmIndexedRasterState.current().minSampleShading(savedIndexedValue);
        GLStateManager.ctx().batchStateGeneration = savedGeneration;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static float queriedValue() {
        return GLSMQueries.glGetFloat(GL_MIN_SAMPLE_SHADING_VALUE);
    }

    private static void assertBothSeats(float expected, String message) {
        assertEquals(expected, queriedValue(), message + " (GLSM query seat)");
        assertEquals(expected, GlsmIndexedRasterState.current().minSampleShading(),
                message + " (indexed record)");
    }

    @Test
    void outOfRangeValuesClampOnceInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();

            GLSMRasterizer.glMinSampleShading(-0.5f);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a value below 0 clamps, it does not error (BYPASS_CACHE=" + bypass + ")");
            assertBothSeats(0.0f, "a value below 0 answers as 0");

            GLSMRasterizer.glMinSampleShading(1.5f);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a value above 1 clamps, it does not error");
            assertBothSeats(1.0f, "a value above 1 answers as 1");

            GLSMRasterizer.glMinSampleShading(Float.POSITIVE_INFINITY);
            assertBothSeats(1.0f, "+Infinity clamps to 1");
            GLSMRasterizer.glMinSampleShading(Float.NEGATIVE_INFINITY);
            assertBothSeats(0.0f, "-Infinity clamps to 0");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "infinite values clamp, they do not error");

            GLSMRasterizer.glMinSampleShading(0.25f);
            assertBothSeats(0.25f, "an in-range value lands unchanged");
            GLSMRasterizer.glMinSampleShading(0.0f);
            assertBothSeats(0.0f, "the 0 boundary stays valid");
            GLSMRasterizer.glMinSampleShading(1.0f);
            assertBothSeats(1.0f, "the 1 boundary stays valid");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "boundary values record no error");
        }
    }

    @Test
    void nanIsRefusedWholeOnEveryRouteAndMovesNothing() throws Exception {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            GLSMRasterizer.glMinSampleShading(0.25f);
            DirectGlExecutor.EXECUTOR.getError();
            final int generation = GLStateManager.ctx().batchStateGeneration;
            final long version = GlsmIndexedRasterState.current().version();

            GLSMRasterizer.glMinSampleShading(Float.NaN);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "NaN records GL_INVALID_VALUE (BYPASS_CACHE=" + bypass + ")");

            Object previousEntry = installEntry();
            try {
                callCapture(Float.NaN);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "the capture route converges on the same refusal");
            } finally {
                restoreEntry(previousEntry);
            }

            assertBothSeats(0.25f, "a refused NaN leaves both records unchanged");
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused NaN must not bump the batch generation");
            assertEquals(version, GlsmIndexedRasterState.current().version(),
                    "a refused NaN must not bump the indexed record version");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void captureRouteWritesTheQuerySeatToo() throws Exception {
        GLSMRasterizer.glMinSampleShading(0.25f);
        DirectGlExecutor.EXECUTOR.getError();
        Object previousEntry = installEntry();
        try {
            callCapture(0.5f);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a valid capture write records no error");
            assertBothSeats(0.5f, "a capture write lands in both records");

            callCapture(Float.POSITIVE_INFINITY);
            assertBothSeats(1.0f, "a capture +Infinity clamps to 1 in both records");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a capture infinite value clamps, it does not error");

            // The capture float-query route answers the same seat, in both
            // spellings, and writes exactly one component: it used to fall
            // through to the default single zero whatever was set, like the
            // bypass-cache query route.
            GLSMRasterizer.glMinSampleShading(0.375f);
            ByteBuffer buffer = MemoryUtil.memAlloc(16);
            try {
                long address = MemoryUtil.memAddress(buffer);
                MemoryUtil.memPutFloat(address, -777.25f);
                MemoryUtil.memPutFloat(address + 4L, -777.25f);
                DirectGlCaptureEntry.getFloats(GL_MIN_SAMPLE_SHADING_VALUE, address, false);
                assertEquals(0.375f, MemoryUtil.memGetFloat(address),
                        "the capture float query answers the recorded rate");
                assertEquals(-777.25f, MemoryUtil.memGetFloat(address + 4L),
                        "a one-component answer writes no second component");
                MemoryUtil.memPutDouble(address, -777.25);
                MemoryUtil.memPutDouble(address + 8L, -777.25);
                DirectGlCaptureEntry.getFloats(GL_MIN_SAMPLE_SHADING_VALUE, address, true);
                assertEquals(0.375, MemoryUtil.memGetDouble(address),
                        "the capture double query answers the recorded rate");
                assertEquals(-777.25, MemoryUtil.memGetDouble(address + 8L),
                        "a one-component double answer writes no second component");
            } finally {
                MemoryUtil.memFree(buffer);
            }
        } finally {
            restoreEntry(previousEntry);
        }
    }

    @Test
    void displayListRecordsFirstThenClampsOrRefusesOnReplay() throws Exception {
        GLSMRasterizer.glMinSampleShading(0.25f);
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glMinSampleShading(Float.NaN);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "compile-only records a NaN silently, with no error at record time");
        DisplayListManager.glEndList();
        assertBothSeats(0.25f, "compile-only does not execute the call");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "replay validates and records GL_INVALID_VALUE");
        assertBothSeats(0.25f, "replaying a refused NaN moves neither record");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused NaN in a list must not bump the batch generation");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMRasterizer.glMinSampleShading(Float.NaN);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "compile-and-execute errors at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "compile-and-execute errors again on replay");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glMinSampleShading(2.0f);
        DisplayListManager.glEndList();
        assertBothSeats(0.25f, "compile-only does not execute a clamped value");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying an out-of-range value clamps, it does not error");
        assertBothSeats(1.0f, "replay clamps the recorded value to 1 in both records");

        // The capture route records into the list too, instead of moving
        // the indexed record at compile time.
        GLSMRasterizer.glMinSampleShading(0.25f);
        DirectGlExecutor.EXECUTOR.getError();
        Object previousEntry = installEntry();
        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            callCapture(Float.NaN);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "capture compile-only records a NaN silently");
            DisplayListManager.glEndList();
            assertBothSeats(0.25f, "capture compile-only executes nothing");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "capture replay validates and records GL_INVALID_VALUE");
            assertBothSeats(0.25f, "capture replay of a refused NaN moves neither record");
        } finally {
            restoreEntry(previousEntry);
        }
    }

    // Same reflection harness as CaptureFloatStateRouteContractTest, except
    // the previously installed entry is captured and restored, never nulled
    // over live wiring.
    private static Object installEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previous = installed.get(null);
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        installed.set(null, ctor.newInstance());
        return previous;
    }

    private static void restoreEntry(Object previous) throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previous);
    }

    private static void callCapture(float value) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        args[0] = Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get("glMinSampleShading")), args);
    }
}
