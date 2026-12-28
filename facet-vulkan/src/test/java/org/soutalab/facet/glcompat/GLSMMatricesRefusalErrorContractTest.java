package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused matrix call records its GL error, not just the refusal: an
 * undefined glMatrixMode mode is GL_INVALID_ENUM, a push on a full stack
 * is GL_STACK_OVERFLOW and a pop on a stack holding only its base matrix
 * is GL_STACK_UNDERFLOW, each with mode, stack and generation unchanged
 * in both cache modes. The GLSM matrix guards dropped all three
 * silently (the invalid mode was even recorded into a compiling display
 * list first), so glGetError reported GL_NO_ERROR for calls GL errors
 * on. A refusal while merely compiling a display list records nothing
 * and is not replayed; a recorded push/pop errors only when it executes.
 */
final class GLSMMatricesRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int BAD = 0x1234;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780229;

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
    void invalidMatrixModeRecordsInvalidEnumInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            DirectGlExecutor.EXECUTOR.getError();
            int mvGeneration = GLSMMatrices.getMvGeneration();
            int projGeneration = GLSMMatrices.getProjGeneration();
            int texGeneration = GLSMMatrices.getTexMatrixGeneration();

            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                // An undefined mode, a matrix query token (not a mode), and
                // the values just outside the defined mode ranges.
                for (int invalid : new int[] {BAD, GL11.GL_MODELVIEW_MATRIX,
                        GL11.GL_MODELVIEW - 1, GL11.GL_COLOR + 1}) {
                    GLSMMatrices.glMatrixMode(invalid);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                            "invalid glMatrixMode " + invalid + " records GL_INVALID_ENUM"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(GL11.GL_PROJECTION, GLStateManager.ctx().matrixMode.getMode(),
                            "a refused glMatrixMode leaves the mode unchanged"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                }
            }
            assertEquals(mvGeneration, GLSMMatrices.getMvGeneration(),
                    "recording the error must not move the modelview generation");
            assertEquals(projGeneration, GLSMMatrices.getProjGeneration(),
                    "recording the error must not move the projection generation");
            assertEquals(texGeneration, GLSMMatrices.getTexMatrixGeneration(),
                    "recording the error must not move the texture generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");

            // Valid boundary modes still land and record no error,
            // GL_COLOR included.
            GLStateManager.BYPASS_CACHE = false;
            for (int mode : new int[] {GL11.GL_MODELVIEW, GL11.GL_PROJECTION,
                    GL11.GL_TEXTURE, GL11.GL_COLOR}) {
                GLSMMatrices.glMatrixMode(mode);
                assertEquals(mode, GLStateManager.ctx().matrixMode.getMode(),
                        "valid glMatrixMode " + mode + " lands");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "valid glMatrixMode " + mode + " records no error");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(mode0);
            GLStateManager.BYPASS_CACHE = bypassCache;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void pushOverflowAndPopUnderflowRecordStackErrorsInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            DirectGlExecutor.EXECUTOR.getError();
            int depth0 = projectionDepth();

            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                int pushed = 0;
                try {
                    while (projectionDepth() < GLStateManager.MAX_PROJECTION_STACK_DEPTH) {
                        GLSMMatrices.glPushMatrix();
                        pushed++;
                        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                                "a push below the limit records no error"
                                        + " (BYPASS_CACHE=" + bypass + ")");
                    }
                    float[] top = new float[16];
                    GLSMMatrices.getProjectionMatrix().get(top);
                    GLSMMatrices.glPushMatrix();
                    assertEquals(GL11.GL_STACK_OVERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                            "a push on a full stack records GL_STACK_OVERFLOW"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(GLStateManager.MAX_PROJECTION_STACK_DEPTH, projectionDepth(),
                            "a refused push leaves the depth unchanged"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    float[] after = new float[16];
                    GLSMMatrices.getProjectionMatrix().get(after);
                    for (int i = 0; i < 16; i++) {
                        assertEquals(top[i], after[i], 0.0f,
                                "a refused push leaves the top unchanged, element " + i);
                    }
                } finally {
                    for (int i = 0; i < pushed; i++) {
                        GLSMMatrices.glPopMatrix();
                    }
                    DirectGlExecutor.EXECUTOR.getError();
                }
                assertEquals(depth0, projectionDepth(),
                        "the overflow leg restores the starting depth");

                // Drain to the base matrix, snapshoting each level so the
                // stack is restored exactly, then pop once too many.
                List<float[]> levels = new ArrayList<>();
                try {
                    while (projectionDepth() > 1) {
                        float[] level = new float[16];
                        GLSMMatrices.getProjectionMatrix().get(level);
                        levels.add(level);
                        GLSMMatrices.glPopMatrix();
                    }
                    DirectGlExecutor.EXECUTOR.getError();
                    int generation = GLSMMatrices.getProjGeneration();
                    GLSMMatrices.glPopMatrix();
                    assertEquals(GL11.GL_STACK_UNDERFLOW, DirectGlExecutor.EXECUTOR.getError(),
                            "a pop on the base matrix records GL_STACK_UNDERFLOW"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(1, projectionDepth(),
                            "a refused pop leaves the depth unchanged"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                    assertEquals(generation, GLSMMatrices.getProjGeneration(),
                            "a refused pop does not bump the generation"
                                    + " (BYPASS_CACHE=" + bypass + ")");
                } finally {
                    for (int i = levels.size() - 1; i >= 0; i--) {
                        GLSMMatrices.glPushMatrix();
                        GLSMMatrices.glLoadMatrix(FloatBuffer.wrap(levels.get(i)));
                    }
                    DirectGlExecutor.EXECUTOR.getError();
                }
                assertEquals(depth0, projectionDepth(),
                        "the underflow leg restores the starting depth");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(mode0);
            GLStateManager.BYPASS_CACHE = bypassCache;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void compileTimeRefusalsRecordAndErrorOnReplay() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int mode0 = GLStateManager.ctx().matrixMode.getMode();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            DirectGlExecutor.EXECUTOR.getError();
            int depth0 = projectionDepth();

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMMatrices.glMatrixMode(BAD);
            GLSMMatrices.glPushMatrix();
            GLSMMatrices.glPopMatrix();
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused call merely compiled records no error at compile time");
            assertEquals(GL11.GL_PROJECTION, GLStateManager.ctx().matrixMode.getMode(),
                    "compiling does not execute the refused mode");
            assertEquals(depth0, projectionDepth(), "compiling does not execute push/pop");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the list re-enters the guard: the refused mode was recorded"
                            + " and records GL_INVALID_ENUM on replay");
            assertEquals(GL11.GL_PROJECTION, GLStateManager.ctx().matrixMode.getMode(),
                    "replay leaves the mode unchanged");
            assertEquals(depth0, projectionDepth(), "replayed push/pop balance");

            // Compile-and-execute errors at once, and records the refused
            // call so replay errors again.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMMatrices.glMatrixMode(BAD);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused mode under compile-and-execute records GL_INVALID_ENUM at once");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the refused mode was recorded, so replay records GL_INVALID_ENUM again");
            assertEquals(GL11.GL_PROJECTION, GLStateManager.ctx().matrixMode.getMode(),
                    "replay still leaves the mode unchanged");
        } finally {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(mode0);
            GLStateManager.BYPASS_CACHE = bypassCache;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static int projectionDepth() {
        return GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
    }
}
