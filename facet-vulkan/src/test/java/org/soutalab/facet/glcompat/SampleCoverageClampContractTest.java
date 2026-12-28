package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * {@code glSampleCoverage} clamps its value into [0,1] in GL rather than
 * erroring, and the GLSM seat's recorded pair (mirrored into the executor
 * tracker for the bypass-cache query route) is what
 * {@code GL_SAMPLE_COVERAGE_VALUE} answers from, so storing the raw value
 * made the query answer a coverage GL never held. The clamp now happens
 * once in the seat, so both records and both query routes agree. NaN
 * cannot be clamped into order, so the whole call is
 * refused with {@code GL_INVALID_VALUE}: neither the value nor the invert
 * flag moves and the batch-state generation does not bump. Display-list
 * recording still comes first, so compile-only records silently and the
 * refusal (or the clamp) lands on replay. The tracker mirror is replayed
 * from the bound context on a context rebind, so the bypass-cache queries
 * never answer the previous context's coverage.
 */
final class SampleCoverageClampContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780261;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final float savedValue = GLStateManager.ctx().sampleCoverageValue;
    private final boolean savedInvert = GLStateManager.ctx().sampleCoverageInvert;
    private final int savedGeneration = GLStateManager.ctx().batchStateGeneration;
    // The executor tracker's mirror, read through its own query answers.
    private final float savedTrackerValue =
            DirectGlExecutor.EXECUTOR.getFloat(GL13.GL_SAMPLE_COVERAGE_VALUE);
    private final boolean savedTrackerInvert =
            DirectGlExecutor.EXECUTOR.getBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT);

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        // Restore the pair exactly as found, without going through the seat;
        // a successful call bumps the batch generation, so restore that too,
        // and put the executor tracker's mirror back as found.
        GLStateManager.ctx().sampleCoverageValue = savedValue;
        GLStateManager.ctx().sampleCoverageInvert = savedInvert;
        GLStateManager.ctx().batchStateGeneration = savedGeneration;
        DirectGlExecutor.EXECUTOR.sampleCoverage(savedTrackerValue, savedTrackerInvert);
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static float queriedValue() {
        return GLSMQueries.glGetFloat(GL13.GL_SAMPLE_COVERAGE_VALUE);
    }

    @Test
    void outOfRangeValuesClampOnceInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();

            GLSMRasterizer.glSampleCoverage(-0.5f, true);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a value below 0 clamps, it does not error (BYPASS_CACHE=" + bypass + ")");
            assertEquals(0.0f, queriedValue(), "a value below 0 answers as 0");
            assertTrue(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                    "the invert flag still lands with a clamped value");

            GLSMRasterizer.glSampleCoverage(1.5f, false);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a value above 1 clamps, it does not error");
            assertEquals(1.0f, queriedValue(), "a value above 1 answers as 1");
            assertFalse(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                    "the invert flag still lands with a clamped value");

            GLSMRasterizer.glSampleCoverage(Float.POSITIVE_INFINITY, false);
            assertEquals(1.0f, queriedValue(), "+Infinity clamps to 1");
            GLSMRasterizer.glSampleCoverage(Float.NEGATIVE_INFINITY, false);
            assertEquals(0.0f, queriedValue(), "-Infinity clamps to 0");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "infinite values clamp, they do not error");

            GLSMRasterizer.glSampleCoverage(0.25f, true);
            assertEquals(0.25f, queriedValue(), "an in-range value lands unchanged");
            GLSMRasterizer.glSampleCoverage(0.0f, false);
            assertEquals(0.0f, queriedValue(), "the 0 boundary stays valid");
            GLSMRasterizer.glSampleCoverage(1.0f, false);
            assertEquals(1.0f, queriedValue(), "the 1 boundary stays valid");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "boundary values record no error");
        }
    }

    @Test
    void nanIsRefusedWholeAndMovesNothing() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            GLSMRasterizer.glSampleCoverage(0.25f, true);
            DirectGlExecutor.EXECUTOR.getError();
            final int generation = GLStateManager.ctx().batchStateGeneration;

            GLSMRasterizer.glSampleCoverage(Float.NaN, false);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "NaN records GL_INVALID_VALUE (BYPASS_CACHE=" + bypass + ")");
            GLStateManager.glSampleCoverage(Float.NaN, false);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "the GLStateManager spelling converges on the same refusal");
            NativeRasterState.glSampleCoverage(Float.NaN, false);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "the transformer door converges on the same refusal");

            assertEquals(0.25f, queriedValue(), "a refused NaN leaves the value unchanged");
            assertTrue(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                    "a refused NaN leaves the invert flag unchanged");
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused NaN must not bump the batch generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void displayListRecordsFirstThenClampsOrRefusesOnReplay() {
        GLSMRasterizer.glSampleCoverage(0.25f, true);
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glSampleCoverage(Float.NaN, false);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "compile-only records a NaN silently, with no error at record time");
        DisplayListManager.glEndList();
        assertEquals(0.25f, queriedValue(), "compile-only does not execute the call");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "replay validates and records GL_INVALID_VALUE");
        assertEquals(0.25f, queriedValue(), "replaying a refused NaN moves no value");
        assertTrue(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                "replaying a refused NaN moves no invert flag");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused NaN in a list must not bump the batch generation");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMRasterizer.glSampleCoverage(Float.NaN, false);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "compile-and-execute errors at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "compile-and-execute errors again on replay");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glSampleCoverage(2.0f, false);
        DisplayListManager.glEndList();
        assertEquals(0.25f, queriedValue(), "compile-only does not execute a clamped value");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying an out-of-range value clamps, it does not error");
        assertEquals(1.0f, queriedValue(), "replay clamps the recorded value to 1");
        assertFalse(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                "replay lands the recorded invert flag");
    }

    @Test
    void contextRebindReplayRestoresTrackerPairFromBoundContext() {
        // Context A sets a non-default pair; the seat mirrors it into the
        // executor tracker that answers the bypass-cache queries.
        GLSMRasterizer.glSampleCoverage(0.25f, true);
        assertEquals(0.25f, DirectGlExecutor.EXECUTOR.getFloat(GL13.GL_SAMPLE_COVERAGE_VALUE),
                "the tracker holds context A's value before the rebind");
        assertTrue(DirectGlExecutor.EXECUTOR.getBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                "the tracker holds context A's invert flag before the rebind");

        // Binding context B swaps the ctx pair without an executor call;
        // the rebind replay is what must move the tracker mirror with it.
        GLStateManager.ctx().sampleCoverageValue = 1.0f;
        GLStateManager.ctx().sampleCoverageInvert = false;
        GLSMAttribStack.replayStateToBackend();
        assertEquals(1.0f, DirectGlExecutor.EXECUTOR.getFloat(GL13.GL_SAMPLE_COVERAGE_VALUE),
                "after rebinding to the default context the tracker answers its value, not A's");
        assertFalse(DirectGlExecutor.EXECUTOR.getBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                "after rebinding to the default context the tracker answers its invert flag, not A's");

        // And back the other way: a non-default bound pair replaces a
        // stale default tracker pair on replay.
        GLStateManager.ctx().sampleCoverageValue = 0.5f;
        GLStateManager.ctx().sampleCoverageInvert = true;
        GLSMAttribStack.replayStateToBackend();
        GLStateManager.BYPASS_CACHE = true;
        assertEquals(0.5f, queriedValue(),
                "the bypass-cache query answers the bound context's value after replay");
        assertTrue(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                "the bypass-cache query answers the bound context's invert flag after replay");
    }
}
