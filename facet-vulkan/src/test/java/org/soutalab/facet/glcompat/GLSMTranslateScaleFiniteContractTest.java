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
 * A non-finite glTranslate/glScale component (or a finite double that
 * casts to float infinity) multiplied NaN/Infinity into the tracked
 * stack top and baked it into a compiling display list's relative
 * transform, poisoning every later draw until pop/loadIdentity — the
 * glRotatef hole (#6703) in the two sibling entries. GL defines no
 * error for these inputs, so the refusal is silent like glRotatef:
 * stack, generation and error flag all stand. A refusal while merely
 * compiling records the raw TRANSLATE/SCALE command so replay
 * re-enters the guard and refuses again; compile-and-execute refuses
 * at once and again on replay. Zero and negative scale factors and
 * huge finite translates stay valid.
 */
final class GLSMTranslateScaleFiniteContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780297;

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
    void nonFiniteTranslateAndScaleLeaveStackAndGenerationStanding() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        float[] top0 = modelViewTop();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(1.0f, 2.0f, 3.0f);
            DirectGlExecutor.EXECUTOR.getError();
            float[] seeded = modelViewTop();
            int generation = GLSMMatrices.getMvGeneration();

            // Every component position, both signs of infinity, both
            // entry spellings, and the double overloads that delegate
            // through the float cast.
            GLSMMatrices.glTranslatef(Float.NaN, 0.0f, 0.0f);
            GLSMMatrices.glTranslatef(0.0f, Float.POSITIVE_INFINITY, 0.0f);
            GLSMMatrices.glTranslatef(0.0f, 0.0f, Float.NEGATIVE_INFINITY);
            GLSMMatrices.glTranslated(Double.NaN, 0.0, 0.0);
            GLSMMatrices.glTranslated(0.0, 1.0e308, 0.0);
            GLSMMatrices.glTranslatef(0.0, 0.0, Double.POSITIVE_INFINITY);
            GLSMMatrices.glScalef(Float.NaN, 1.0f, 1.0f);
            GLSMMatrices.glScalef(1.0f, Float.NEGATIVE_INFINITY, 1.0f);
            GLSMMatrices.glScalef(1.0f, 1.0f, Float.NaN);
            GLSMMatrices.glScaled(1.0, Double.NaN, 1.0);
            GLSMMatrices.glScaled(-1.0e308, 1.0, 1.0);
            GLSMMatrices.glScalef(1.0, 1.0, Double.NaN);
            assertTopEquals(seeded, "a refused translate/scale leaves the stack top unchanged");
            assertEquals(generation, GLSMMatrices.getMvGeneration(),
                    "a refused translate/scale does not bump the matrix generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "GL defines no error for a non-finite translate/scale; refusal is silent");

            // Bypass-cache mode refuses the same way: no generation, no error.
            GLStateManager.BYPASS_CACHE = true;
            GLSMMatrices.glTranslatef(Float.NaN, 0.0f, 0.0f);
            GLSMMatrices.glScaled(Double.POSITIVE_INFINITY, 1.0, 1.0);
            assertEquals(generation, GLSMMatrices.getMvGeneration(),
                    "bypass-cache refusal does not bump the generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "bypass-cache refusal records no error");
            GLStateManager.BYPASS_CACHE = false;

            // Valid boundaries still land: zero and negative scale, and a
            // huge finite translate.
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glScalef(0.0f, -2.0f, 1.0f);
            float[] scaled = modelViewTop();
            assertEquals(0.0f, scaled[0], 0.0f, "zero scale factor is valid and lands");
            assertEquals(-2.0f, scaled[5], 0.0f, "negative scale factor is valid and lands");
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(1.0e30f, -1.0e30f, 0.0f);
            float[] moved = modelViewTop();
            assertEquals(1.0e30f, moved[12], 0.0f, "huge finite translate lands");
            assertEquals(-1.0e30f, moved[13], 0.0f, "huge finite translate lands");
            assertTrue(GLSMMatrices.getMvGeneration() != generation,
                    "valid calls still move the modelview generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid translate/scale record no error");
        } finally {
            restoreModelView(mode0, top0, bypassCache);
        }
    }

    @Test
    void compileTimeRefusalsRecordAndRefuseAgainOnReplay() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        float[] top0 = modelViewTop();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glTranslatef(4.0f, 5.0f, 6.0f);
            DirectGlExecutor.EXECUTOR.getError();
            float[] seeded = modelViewTop();
            int generation = GLSMMatrices.getMvGeneration();

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMMatrices.glTranslatef(Float.NaN, 0.0f, 0.0f);
            GLSMMatrices.glScaled(1.0, Double.POSITIVE_INFINITY, 1.0);
            DisplayListManager.glEndList();
            assertTopEquals(seeded, "compiling does not execute the refused calls");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "refused calls merely compiled record no error");

            DisplayListManager.glCallList(LIST_ID);
            assertTopEquals(seeded, "replay re-enters the guard and refuses again");
            assertEquals(generation, GLSMMatrices.getMvGeneration(),
                    "replay of refused calls does not move the generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "replay refusal is silent like the direct call");

            // Compile-and-execute refuses at once, and records the
            // refused calls so replay refuses again.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMMatrices.glScalef(Float.POSITIVE_INFINITY, 1.0f, 1.0f);
            GLSMMatrices.glTranslated(0.0, 0.0, Double.NaN);
            DisplayListManager.glEndList();
            assertTopEquals(seeded, "compile-and-execute does not apply the refused calls");
            DisplayListManager.glCallList(LIST_ID);
            assertTopEquals(seeded, "the refused calls were recorded, so replay refuses again");
            assertEquals(generation, GLSMMatrices.getMvGeneration(),
                    "compile-and-execute and replay refusals do not move the generation");
        } finally {
            restoreModelView(mode0, top0, bypassCache);
        }
    }

    private static float[] modelViewTop() {
        float[] top = new float[16];
        GLSMMatrices.getModelViewMatrix().get(top);
        return top;
    }

    private static void assertTopEquals(float[] expected, String message) {
        float[] actual = modelViewTop();
        for (int i = 0; i < 16; i++) {
            assertEquals(expected[i], actual[i], 0.0f, message + ", element " + i);
        }
    }

    private static void restoreModelView(int mode0, float[] top0, boolean bypassCache) {
        GLStateManager.BYPASS_CACHE = false;
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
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
