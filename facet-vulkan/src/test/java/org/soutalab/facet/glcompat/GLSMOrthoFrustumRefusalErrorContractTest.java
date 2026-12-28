package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused glOrtho/glFrustum records GL_INVALID_VALUE, not just the
 * refusal: equal left/right, bottom/top or near/far planes (and, for
 * glFrustum, a non-positive near or far plane) are GL_INVALID_VALUE with
 * the stack and generation unchanged. The GLSM setters multiplied the
 * Inf/NaN matrix into the tracked stack silently, and a compiling
 * display list baked it into the relative transform, so glGetError
 * reported GL_NO_ERROR and replay applied the poisoned matrix. A refusal
 * while merely compiling records the raw command and errors on replay;
 * compile-and-execute errors at once and again on replay.
 */
final class GLSMOrthoFrustumRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780295;

    @BeforeEach
    void holder() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
    }

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void refusedOrthoAndFrustumRecordInvalidValueWithStackStanding() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        float[] top0 = projectionTop();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glOrtho(-2.0, 2.0, -1.0, 1.0, -1.0, 3.0);
            DirectGlExecutor.EXECUTOR.getError();
            float[] seeded = projectionTop();
            int generation = GLSMMatrices.getProjGeneration();

            double[][] refusedOrtho = {
                    {1.0, 1.0, -1.0, 1.0, -1.0, 1.0},   // left == right
                    {-1.0, 1.0, 2.0, 2.0, -1.0, 1.0},   // bottom == top
                    {-1.0, 1.0, -1.0, 1.0, 1.5, 1.5},   // near == far
                    {Double.NaN, 1.0, -1.0, 1.0, -1.0, 1.0},
                    {-1.0, Double.POSITIVE_INFINITY, -1.0, 1.0, -1.0, 1.0},
                    // Distinct doubles that cast to the same float plane.
                    {1.0, 1.0 + 1.0e-9, -1.0, 1.0, -1.0, 1.0},
            };
            for (double[] planes : refusedOrtho) {
                GLSMMatrices.glOrtho(planes[0], planes[1], planes[2], planes[3], planes[4], planes[5]);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "refused glOrtho records GL_INVALID_VALUE");
                assertTopEquals(seeded, "a refused glOrtho leaves the stack top unchanged");
            }

            double[][] refusedFrustum = {
                    {1.0, 1.0, -1.0, 1.0, 0.1, 10.0},   // left == right
                    {-1.0, 1.0, 2.0, 2.0, 0.1, 10.0},   // bottom == top
                    {-1.0, 1.0, -1.0, 1.0, 2.0, 2.0},   // near == far
                    {-1.0, 1.0, -1.0, 1.0, 0.0, 10.0},  // near == 0
                    {-1.0, 1.0, -1.0, 1.0, -0.1, 10.0}, // near < 0
                    {-1.0, 1.0, -1.0, 1.0, 0.1, -10.0}, // far < 0
                    {-1.0, 1.0, -1.0, 1.0, Double.NaN, 10.0},
            };
            for (double[] planes : refusedFrustum) {
                GLSMMatrices.glFrustum(planes[0], planes[1], planes[2], planes[3], planes[4], planes[5]);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "refused glFrustum records GL_INVALID_VALUE");
                assertTopEquals(seeded, "a refused glFrustum leaves the stack top unchanged");
            }
            assertEquals(generation, GLSMMatrices.getProjGeneration(),
                    "recording the errors must not move the projection generation");

            // Valid boundaries still land and record no error: flipped
            // planes, a negative ortho near, and a tiny positive frustum near.
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glOrtho(2.0, -2.0, 1.0, -1.0, -3.0, -1.0);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "flipped planes and a negative near are valid glOrtho");
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glFrustum(-1.0, 1.0, -1.0, 1.0, 0.001, 10.0);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a tiny positive near is valid glFrustum");
            assertTrue(GLSMMatrices.getProjGeneration() != generation,
                    "valid calls still move the projection generation");
        } finally {
            restoreProjection(mode0, top0, bypassCache);
        }
    }

    @Test
    void compileTimeRefusalsRecordAndErrorOnReplay() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        float[] top0 = projectionTop();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            DirectGlExecutor.EXECUTOR.getError();
            float[] seeded = projectionTop();
            int generation = GLSMMatrices.getProjGeneration();

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMMatrices.glOrtho(1.0, 1.0, -1.0, 1.0, -1.0, 1.0);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused call merely compiled records no error at compile time");
            assertTopEquals(seeded, "compiling does not execute the refused call");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the list re-enters the guard: the refused glOrtho was recorded");
            assertTopEquals(seeded, "replay leaves the stack top unchanged");

            // The glFrustum twin, in its own list so its replay error is
            // not masked by the single error flag.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMMatrices.glFrustum(-1.0, 1.0, -1.0, 1.0, 0.0, 10.0);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused glFrustum merely compiled records no error at compile time");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the list re-enters the guard: the refused glFrustum was recorded");
            assertTopEquals(seeded, "frustum replay leaves the stack top unchanged");
            assertEquals(generation, GLSMMatrices.getProjGeneration(),
                    "replay of refused calls does not move the generation");

            // Compile-and-execute errors at once, and records the refused
            // call so replay errors again.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMMatrices.glOrtho(-1.0, 1.0, 2.0, 2.0, -1.0, 1.0);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused glOrtho under compile-and-execute records GL_INVALID_VALUE at once");
            DisplayListManager.glEndList();
            assertTopEquals(seeded, "compile-and-execute does not apply the refused call");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "the refused glOrtho was recorded, so replay records GL_INVALID_VALUE again");
            assertTopEquals(seeded, "replay still leaves the stack top unchanged");
        } finally {
            restoreProjection(mode0, top0, bypassCache);
        }
    }

    private static float[] projectionTop() {
        float[] top = new float[16];
        GLSMMatrices.getProjectionMatrix().get(top);
        return top;
    }

    private static void assertTopEquals(float[] expected, String message) {
        float[] actual = projectionTop();
        for (int i = 0; i < 16; i++) {
            assertEquals(expected[i], actual[i], 0.0f, message + ", element " + i);
        }
    }

    private static void restoreProjection(int mode0, float[] top0, boolean bypassCache) {
        GLStateManager.BYPASS_CACHE = false;
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        // Direct buffer only: JOML's Matrix4f.set(FloatBuffer) reads via
        // Unsafe at the buffer address, so a heap FloatBuffer.wrap(...)
        // segfaults the test JVM instead of restoring the top.
        FloatBuffer restore = BufferUtils.createFloatBuffer(16);
        restore.put(top0.clone()).flip();
        GLSMMatrices.glLoadMatrix(restore);
        GLSMMatrices.glMatrixMode(mode0);
        GLStateManager.BYPASS_CACHE = bypassCache;
        DirectGlExecutor.EXECUTOR.getError();
    }
}
