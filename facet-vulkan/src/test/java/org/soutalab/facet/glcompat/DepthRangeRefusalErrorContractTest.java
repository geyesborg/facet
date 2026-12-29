package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Contract for the scalar depth range: a NaN end is refused whole with
 * GL_INVALID_VALUE and moves no recorded range or batch generation, in
 * both cache modes. Finite and infinite ends clamp to [0, 1] and stay
 * valid, reversed ranges included. Display lists record first:
 * GL_COMPILE is silent and moves nothing live, replay applies a valid
 * range and errors on a NaN one, and GL_COMPILE_AND_EXECUTE errors at
 * once and again on replay.
 */
final class DepthRangeRefusalErrorContractTest {

    private static void baseline() {
        GLSMDepthStencilAlpha.glDepthRange(0.2, 0.8);
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static void assertRange(double near, double far, String message) {
        double[] range = new double[2];
        GLSMQueries.glGetDouble(GL11.GL_DEPTH_RANGE, range);
        assertEquals(near, range[0], message);
        assertEquals(far, range[1], message);
    }

    @Test
    void nanEndRecordsInvalidValueAndMovesNothingInBothCacheModes() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        try {
            GLStateManager.BYPASS_CACHE = false;
            baseline();
            int generation = GLStateManager.ctx().batchStateGeneration;
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMDepthStencilAlpha.glDepthRange(Double.NaN, 0.5);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "NaN near end (BYPASS_CACHE=" + bypass + ")");
                assertRange(0.2, 0.8, "a NaN near end must move neither end");
                GLSMDepthStencilAlpha.glDepthRange(0.5, Double.NaN);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "NaN far end (BYPASS_CACHE=" + bypass + ")");
                assertRange(0.2, 0.8, "a NaN far end must move neither end");
                GLSMDepthStencilAlpha.glDepthRange(Double.NaN, Double.NaN);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "both ends NaN (BYPASS_CACHE=" + bypass + ")");
                assertRange(0.2, 0.8, "both ends NaN must move neither end");
                assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                        "a refused depth range must not move the batch generation");
            }

            // Boundaries stay valid: out-of-range and infinite ends clamp,
            // and a reversed range is legal GL kept as given.
            GLStateManager.BYPASS_CACHE = false;
            GLSMDepthStencilAlpha.glDepthRange(-1.0, 2.0);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertRange(0.0, 1.0, "finite out-of-range ends clamp to [0, 1]");
            GLSMDepthStencilAlpha.glDepthRange(Double.POSITIVE_INFINITY,
                    Double.NEGATIVE_INFINITY);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertRange(1.0, 0.0, "infinite ends clamp and the reversed range stands");
            GLSMDepthStencilAlpha.glDepthRange(0.25, 0.75);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertRange(0.25, 0.75, "an in-range pair lands as given");
        } finally {
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void depthRangeInDisplayListRecordsFirstAndErrorsOnReplay() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int nanList = 791321;
        int validList = 791322;
        int executeList = 791323;
        try {
            GLStateManager.BYPASS_CACHE = false;
            baseline();

            DisplayListManager.glNewList(nanList, GL11.GL_COMPILE);
            GLSMDepthStencilAlpha.glDepthRange(Double.NaN, 0.5);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused depth range records no error");
            assertRange(0.2, 0.8, "compiling must move nothing live");
            DisplayListManager.glCallList(nanList);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused depth range records GL_INVALID_VALUE");
            assertRange(0.2, 0.8, "replay refusal must move nothing");

            DisplayListManager.glNewList(validList, GL11.GL_COMPILE);
            GLSMDepthStencilAlpha.glDepthRange(0.3, 0.7);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertRange(0.2, 0.8, "a compiled valid range is not live state yet");
            DisplayListManager.glCallList(validList);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertRange(0.3, 0.7, "replay applies the recorded range");

            baseline();
            DisplayListManager.glNewList(executeList, GL11.GL_COMPILE_AND_EXECUTE);
            GLSMDepthStencilAlpha.glDepthRange(0.5, Double.NaN);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "compile-and-execute errors at once");
            DisplayListManager.glEndList();
            assertRange(0.2, 0.8, "compile-and-execute refusal must move nothing");
            DisplayListManager.glCallList(executeList);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "and again on replay");
            assertRange(0.2, 0.8, "replay refusal must move nothing");
        } finally {
            GLStateManager.BYPASS_CACHE = savedBypass;
            DisplayListManager.glDeleteLists(nanList, 1);
            DisplayListManager.glDeleteLists(validList, 1);
            DisplayListManager.glDeleteLists(executeList, 1);
            DisplayListManager.abortIfLeaked();
            GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
