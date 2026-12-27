package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused texenv/texgen call records its GL error, not just the
 * refusal: an undefined target, coord, pname or generation mode is
 * GL_INVALID_ENUM, and a short buffer or non-finite component is
 * GL_INVALID_VALUE, with state and generation unchanged in both cache
 * modes. The GLSM guards returned silently, so glGetError reported
 * GL_NO_ERROR for calls GL errors on. Defined forms this seat does not
 * track (combine params via a float buffer, an int-buffer env colour
 * or texgen plane, LOD bias via the int-buffer form) record no error.
 */
final class GLSMTexEnvGenRefusalErrorContractTest {

    private static final int BAD = 0x1234;
    private static final int GL_POINT_SPRITE = 0x8861;
    private static final int GL_COORD_REPLACE = 0x8862;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780237;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static void assertError(int expected, String what, boolean bypass) {
        assertEquals(expected, DirectGlExecutor.EXECUTOR.getError(),
                what + " (BYPASS_CACHE=" + bypass + ")");
    }

    @Test
    void texEnvRefusalsRecordTheirErrorInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int savedMode = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
                DirectGlExecutor.EXECUTOR.getError();

                GLSMTexEnvGen.glTexEnvi(BAD, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
                assertError(GL11.GL_INVALID_ENUM, "undefined texenv target, scalar int", bypass);
                GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, BAD, 1.0f);
                assertError(GL11.GL_INVALID_ENUM, "undefined texenv pname, scalar float", bypass);
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, 1);
                assertError(GL11.GL_INVALID_ENUM, "buffer-only colour pname, scalar form", bypass);
                GLSMTexEnvGen.glTexEnvi(GL14.GL_TEXTURE_FILTER_CONTROL, GL11.GL_TEXTURE_ENV_MODE, 1);
                assertError(GL11.GL_INVALID_ENUM, "non-LOD-bias pname on filter control", bypass);
                GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, Float.NaN);
                assertError(GL11.GL_INVALID_VALUE, "non-finite texenv scale", bypass);
                GLSMTexEnvGen.glTexEnv(BAD, GL11.GL_TEXTURE_ENV_MODE, FloatBuffer.wrap(new float[] {1}));
                assertError(GL11.GL_INVALID_ENUM, "undefined texenv target, float buffer", bypass);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, BAD, FloatBuffer.wrap(new float[] {1}));
                assertError(GL11.GL_INVALID_ENUM, "undefined texenv pname, float buffer", bypass);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                        FloatBuffer.wrap(new float[] {1, 0, 0}));
                assertError(GL11.GL_INVALID_VALUE, "short env colour buffer", bypass);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                        FloatBuffer.wrap(new float[] {Float.POSITIVE_INFINITY, 0, 0, 1}));
                assertError(GL11.GL_INVALID_VALUE, "non-finite env colour", bypass);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, BAD, IntBuffer.wrap(new int[] {1}));
                assertError(GL11.GL_INVALID_ENUM, "undefined texenv pname, int buffer", bypass);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, IntBuffer.allocate(0));
                assertError(GL11.GL_INVALID_VALUE, "empty texenv int buffer", bypass);

                // Defined but untracked forms record no error.
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                        FloatBuffer.wrap(new float[] {GL13.GL_REPLACE}));
                assertError(GL11.GL_NO_ERROR, "combine param via float buffer stays silent", bypass);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                        IntBuffer.wrap(new int[] {1, 2, 3, 4}));
                assertError(GL11.GL_NO_ERROR, "int-buffer env colour stays silent", bypass);
                GLSMTexEnvGen.glTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL, GL14.GL_TEXTURE_LOD_BIAS,
                        IntBuffer.wrap(new int[] {0}));
                assertError(GL11.GL_NO_ERROR, "int-buffer LOD bias stays silent", bypass);

                assertEquals(GL11.GL_MODULATE,
                        GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                        "a refused texenv call must not move the mode (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void texGenRefusalsRecordTheirErrorInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int savedMode = GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE);
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_OBJECT_LINEAR);
                DirectGlExecutor.EXECUTOR.getError();
                int generation = GLStateManager.getTexGenGeneration();

                GLSMTexEnvGen.glTexGeni(BAD, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_OBJECT_LINEAR);
                assertError(GL11.GL_INVALID_ENUM, "undefined texgen coord, scalar", bypass);
                GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_OBJECT_PLANE, GL11.GL_OBJECT_LINEAR);
                assertError(GL11.GL_INVALID_ENUM, "plane pname in scalar texgen form", bypass);
                GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, BAD);
                assertError(GL11.GL_INVALID_ENUM, "undefined generation mode, scalar", bypass);
                GLSMTexEnvGen.glTexGenf(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, Float.NaN);
                assertError(GL11.GL_INVALID_ENUM, "NaN generation mode casts to no mode", bypass);
                GLSMTexEnvGen.glTexGen(BAD, GL11.GL_OBJECT_PLANE,
                        FloatBuffer.wrap(new float[] {1, 0, 0, 0}));
                assertError(GL11.GL_INVALID_ENUM, "undefined texgen coord, float plane", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, BAD, FloatBuffer.wrap(new float[] {1}));
                assertError(GL11.GL_INVALID_ENUM, "undefined texgen pname, float buffer", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, FloatBuffer.allocate(0));
                assertError(GL11.GL_INVALID_VALUE, "empty texgen mode buffer", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE,
                        DoubleBuffer.wrap(new double[] {BAD}));
                assertError(GL11.GL_INVALID_ENUM, "undefined generation mode, double buffer", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_EYE_PLANE,
                        DoubleBuffer.wrap(new double[] {0, Double.NaN, 0, 0}));
                assertError(GL11.GL_INVALID_VALUE, "non-finite texgen plane", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE,
                        FloatBuffer.wrap(new float[] {1, 0}));
                assertError(GL11.GL_INVALID_VALUE, "short texgen plane buffer", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, IntBuffer.allocate(0));
                assertError(GL11.GL_INVALID_VALUE, "empty texgen int buffer", bypass);
                GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE,
                        IntBuffer.wrap(new int[] {1, 0, 0, 0}));
                assertError(GL11.GL_NO_ERROR, "int-buffer texgen plane stays silent", bypass);

                assertEquals(generation, GLStateManager.getTexGenGeneration(),
                        "a refused texgen call must not bump the generation (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_OBJECT_LINEAR,
                        GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE),
                        "a refused texgen call must not move the mode (BYPASS_CACHE=" + bypass + ")");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            if (savedMode != 0) {
                GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, savedMode);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void getterRefusalsRecordTheirErrorAndWriteNothing() {
        DirectGlExecutor.EXECUTOR.getError();
        assertEquals(0, GLSMTexEnvGen.glGetTexEnvi(BAD, GL11.GL_TEXTURE_ENV_MODE));
        assertError(GL11.GL_INVALID_ENUM, "undefined texenv target, scalar getter", false);
        assertEquals(0, GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, BAD));
        assertError(GL11.GL_INVALID_ENUM, "undefined texenv pname, scalar getter", false);
        assertEquals(0.0f, GLSMTexEnvGen.glGetTexEnvf(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR));
        assertError(GL11.GL_INVALID_ENUM, "buffer-only colour pname, scalar getter", false);

        FloatBuffer floats = FloatBuffer.wrap(new float[] {9, 9, 9, 9});
        GLSMTexEnvGen.glGetTexEnv(BAD, GL11.GL_TEXTURE_ENV_COLOR, floats);
        assertError(GL11.GL_INVALID_ENUM, "undefined texenv target, buffer getter", false);
        assertEquals(9.0f, floats.get(0), "a refused getter must not write");
        IntBuffer ints = IntBuffer.wrap(new int[] {7, 7});
        GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, ints);
        assertError(GL11.GL_INVALID_VALUE, "short env colour getter buffer", false);
        assertEquals(7, ints.get(0), "a refused getter must not partially write");

        assertEquals(0, GLSMTexEnvGen.glGetTexGeni(BAD, GL11.GL_TEXTURE_GEN_MODE));
        assertError(GL11.GL_INVALID_ENUM, "undefined texgen coord, scalar getter", false);
        assertEquals(0, GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_OBJECT_PLANE));
        assertError(GL11.GL_INVALID_ENUM, "plane pname in scalar texgen getter", false);
        FloatBuffer plane = FloatBuffer.wrap(new float[] {9, 9, 9, 9});
        GLSMTexEnvGen.glGetTexGen(BAD, GL11.GL_OBJECT_PLANE, plane);
        assertError(GL11.GL_INVALID_ENUM, "undefined texgen coord, buffer getter", false);
        assertEquals(9.0f, plane.get(0), "a refused getter must not write the throwaway plane");
        DoubleBuffer shortPlane = DoubleBuffer.wrap(new double[] {9, 9});
        GLSMTexEnvGen.glGetTexGen(GL11.GL_S, GL11.GL_EYE_PLANE, shortPlane);
        assertError(GL11.GL_INVALID_VALUE, "short texgen plane getter buffer", false);
        assertEquals(9.0, shortPlane.get(0), "a refused getter must not partially write");
        IntBuffer mode = IntBuffer.wrap(new int[] {7});
        GLSMTexEnvGen.glGetTexGen(GL11.GL_S, BAD, mode);
        assertError(GL11.GL_INVALID_ENUM, "undefined texgen pname, int getter", false);
        assertEquals(7, mode.get(0), "a refused getter must not write");
    }

    @Test
    void pointSpriteCoordReplaceIsDefinedAndAccepted() {
        DirectGlExecutor.EXECUTOR.getError();
        assertTrue(GLSMTexEnvGen.glTexEnvi(GL_POINT_SPRITE, GL_COORD_REPLACE, 1));
        assertTrue(GLSMTexEnvGen.glTexEnvf(GL_POINT_SPRITE, GL_COORD_REPLACE, 1.0f));
        assertTrue(GLSMTexEnvGen.glTexEnv(GL_POINT_SPRITE, GL_COORD_REPLACE,
                FloatBuffer.wrap(new float[] {1})));
        assertTrue(GLSMTexEnvGen.glTexEnv(GL_POINT_SPRITE, GL_COORD_REPLACE,
                IntBuffer.wrap(new int[] {1})));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "POINT_SPRITE/COORD_REPLACE is defined GL, not an undefined enum");
        assertEquals(0, GLSMTexEnvGen.glGetTexEnvi(GL_POINT_SPRITE, GL_COORD_REPLACE));
        FloatBuffer floats = FloatBuffer.wrap(new float[] {9});
        assertTrue(GLSMTexEnvGen.glGetTexEnv(GL_POINT_SPRITE, GL_COORD_REPLACE, floats));
        assertEquals(0.0f, floats.get(0));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
        // A neighbouring undefined pname on the same target still refuses.
        assertFalse(GLSMTexEnvGen.glTexEnvi(GL_POINT_SPRITE, BAD, 1));
        assertError(GL11.GL_INVALID_ENUM, "undefined pname on POINT_SPRITE", false);
        assertFalse(GLSMTexEnvGen.glTexEnv(GL_POINT_SPRITE, GL_COORD_REPLACE, FloatBuffer.allocate(0)));
        assertError(GL11.GL_INVALID_VALUE, "empty COORD_REPLACE buffer", false);
    }

    @Test
    void shortBuffersRefusePerPnameComponentCount() {
        DirectGlExecutor.EXECUTOR.getError();
        for (int count = 0; count < 4; count++) {
            assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                    IntBuffer.allocate(count)), "int env colour count " + count);
            assertError(GL11.GL_INVALID_VALUE, "short int env colour " + count, false);
            assertFalse(GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE,
                    IntBuffer.allocate(count)), "int texgen plane count " + count);
            assertError(GL11.GL_INVALID_VALUE, "short int texgen plane " + count, false);
        }
        assertTrue(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                IntBuffer.allocate(4)), "four-component int env colour is defined");
        assertTrue(GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE,
                IntBuffer.allocate(4)), "four-component int texgen plane is defined");
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
        // Valid scalar pnames through a float buffer still need their one component.
        assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE,
                FloatBuffer.allocate(0)));
        assertError(GL11.GL_INVALID_VALUE, "empty scalar texenv float buffer", false);
        assertFalse(GLSMTexEnvGen.glTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL, GL14.GL_TEXTURE_LOD_BIAS,
                FloatBuffer.allocate(0)));
        assertError(GL11.GL_INVALID_VALUE, "empty LOD bias float buffer", false);
        assertFalse(GLSMTexEnvGen.glTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL, GL14.GL_TEXTURE_LOD_BIAS,
                IntBuffer.allocate(0)));
        assertError(GL11.GL_INVALID_VALUE, "empty LOD bias int buffer", false);
    }

    @Test
    void compileTimeRefusalsErrorOnReplayNotAtCompileTime() {
        int savedMode = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
        try {
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTexEnvGen.glTexEnvi(BAD, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                    FloatBuffer.wrap(new float[] {1, 0}));
            GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, BAD);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "COMPILE-only refusals record no error at compile time");
            assertEquals(GL11.GL_MODULATE,
                    GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                    "a COMPILE-only valid call does not execute yet");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the compiled refusals records their error");
            assertEquals(GL13.GL_COMBINE,
                    GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                    "the compiled valid call applies on replay");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, BAD, 1.0f);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "COMPILE_AND_EXECUTE records the refusal error at once");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the COMPILE_AND_EXECUTE refusal records its error again");

            // Getters are immediate queries: they error even during GL_COMPILE.
            FloatBuffer floats = FloatBuffer.wrap(new float[] {9, 9, 9, 9});
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            assertFalse(GLSMTexEnvGen.glGetTexEnv(BAD, GL11.GL_TEXTURE_ENV_COLOR, floats));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused getter errors during GL_COMPILE");
            assertEquals(9.0f, floats.get(0), "a refused getter writes nothing");
            DisplayListManager.glEndList();
        } finally {
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
