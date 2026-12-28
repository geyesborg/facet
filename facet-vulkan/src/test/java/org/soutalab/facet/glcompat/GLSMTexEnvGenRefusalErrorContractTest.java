package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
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
 * track (an int-buffer env colour or texgen plane, LOD bias via the
 * buffer form) record no error.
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
        int savedCombineRgb = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB);
        int unit = GLStateManager.getActiveTextureUnit();
        int savedNativeCombine = org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                .unitParameter(unit, GL13.GL_COMBINE_RGB);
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
                assertTrue(GLSMTexEnvGen.glTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                        GL14.GL_TEXTURE_LOD_BIAS, FloatBuffer.wrap(new float[] {0.5f})),
                        "non-empty float-buffer LOD bias is defined, not unsupported");
                assertError(GL11.GL_NO_ERROR, "float-buffer LOD bias stays silent", bypass);
                assertEquals(GL13.GL_REPLACE,
                        GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB),
                        "a scalar pname through a float buffer lands in the seat");

                assertEquals(GL11.GL_MODULATE,
                        GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                        "a refused texenv call must not move the mode (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, savedCombineRgb);
            org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                    .parameter(unit, GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, savedNativeCombine);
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
            // savedMode 0 is the seat's unset default, not a restorable
            // mode: reset both seats to GL_EYE_LINEAR rather than leak
            // the GL_OBJECT_LINEAR this test set.
            int restoreMode = savedMode != 0 ? savedMode : GL11.GL_EYE_LINEAR;
            GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, restoreMode);
            org.soutalab.facet.vulkan.NativeTexGen.current()
                    .setMode(org.soutalab.facet.vulkan.NativeTexGen.S, restoreMode);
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

        // LOD bias getter: validate the one component, then write 0.
        assertFalse(GLSMTexEnvGen.glGetTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                GL14.GL_TEXTURE_LOD_BIAS, FloatBuffer.allocate(0)));
        assertError(GL11.GL_INVALID_VALUE, "empty LOD bias float getter buffer", false);
        assertFalse(GLSMTexEnvGen.glGetTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                GL14.GL_TEXTURE_LOD_BIAS, IntBuffer.allocate(0)));
        assertError(GL11.GL_INVALID_VALUE, "empty LOD bias int getter buffer", false);
        FloatBuffer lodFloat = FloatBuffer.wrap(new float[] {9});
        assertTrue(GLSMTexEnvGen.glGetTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                GL14.GL_TEXTURE_LOD_BIAS, lodFloat));
        assertEquals(0.0f, lodFloat.get(0), "LOD bias float getter writes its answer");
        IntBuffer lodInt = IntBuffer.wrap(new int[] {7});
        assertTrue(GLSMTexEnvGen.glGetTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                GL14.GL_TEXTURE_LOD_BIAS, lodInt));
        assertEquals(0, lodInt.get(0), "LOD bias int getter writes its answer");
        FloatBuffer lodBad = FloatBuffer.wrap(new float[] {9});
        assertFalse(GLSMTexEnvGen.glGetTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                GL11.GL_TEXTURE_ENV_MODE, lodBad));
        assertError(GL11.GL_INVALID_ENUM, "non-LOD-bias pname on filter control getter", false);
        assertEquals(9.0f, lodBad.get(0), "a refused LOD getter writes nothing");
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());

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
    void replayMirrorsTexGenAndTexEnvFloatScalarIntoNativeSeats() throws Exception {
        var nativeTexGen = org.soutalab.facet.vulkan.NativeTexGen.current();
        var nativeEnv = org.soutalab.facet.vulkan.NativeTextureEnvironment.current();
        int unit = GLStateManager.getActiveTextureUnit();
        int savedTexGenMode = GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE);
        int savedCombineRgb = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB);
        int savedNativeCombine = nativeEnv.unitParameter(unit, GL13.GL_COMBINE_RGB);
        int[] savedNativeModes = nativeModes(nativeTexGen).clone();
        float[][] savedEyePlanes = clonePlanes(nativeTexGen);
        FloatBuffer savedPlaneBuffer = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexGen(GL11.GL_S, GL11.GL_EYE_PLANE, savedPlaneBuffer);
        float[] savedGlsmEyePlane = new float[4];
        savedPlaneBuffer.get(savedGlsmEyePlane);
        try {
            nativeTexGen.setMode(org.soutalab.facet.vulkan.NativeTexGen.S, GL11.GL_EYE_LINEAR);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_OBJECT_LINEAR);
            GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_EYE_PLANE,
                    FloatBuffer.wrap(new float[] {2, 0, 0, 0}));
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                    FloatBuffer.wrap(new float[] {GL13.GL_REPLACE}));
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_EYE_LINEAR, nativeModes(nativeTexGen)[0],
                    "a COMPILE-only texgen write does not mirror yet");
            assertEquals(savedNativeCombine, nativeEnv.unitParameter(unit, GL13.GL_COMBINE_RGB),
                    "a COMPILE-only texenv float scalar does not mirror yet");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(GL11.GL_OBJECT_LINEAR, nativeModes(nativeTexGen)[0],
                    "replay mirrors the texgen mode into NativeTexGen");
            assertEquals(GL11.GL_OBJECT_LINEAR,
                    GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE));
            assertTrue(nativeEyePlanes(nativeTexGen)[0][0] != savedEyePlanes[0][0]
                            || nativeEyePlanes(nativeTexGen)[0][3] != savedEyePlanes[0][3],
                    "replay mirrors the texgen eye plane into NativeTexGen");
            assertEquals(GL13.GL_REPLACE, nativeEnv.unitParameter(unit, GL13.GL_COMBINE_RGB),
                    "replay mirrors the texenv float scalar into NativeTextureEnvironment");
            assertEquals(GL13.GL_REPLACE,
                    GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB));
        } finally {
            int restoreMode = savedTexGenMode != 0 ? savedTexGenMode : GL11.GL_EYE_LINEAR;
            GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, restoreMode);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, savedCombineRgb);
            GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_EYE_PLANE, FloatBuffer.wrap(savedGlsmEyePlane));
            nativeEnv.parameter(unit, GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, savedNativeCombine);
            System.arraycopy(savedNativeModes, 0, nativeModes(nativeTexGen), 0, savedNativeModes.length);
            float[][] planes = nativeEyePlanes(nativeTexGen);
            for (int i = 0; i < planes.length; i++) {
                System.arraycopy(savedEyePlanes[i], 0, planes[i], 0, planes[i].length);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static int[] nativeModes(org.soutalab.facet.vulkan.NativeTexGen texGen) throws Exception {
        var field = org.soutalab.facet.vulkan.NativeTexGen.class.getDeclaredField("mode");
        field.setAccessible(true);
        return (int[]) field.get(texGen);
    }

    private static float[][] nativeEyePlanes(org.soutalab.facet.vulkan.NativeTexGen texGen) throws Exception {
        var field = org.soutalab.facet.vulkan.NativeTexGen.class.getDeclaredField("eyePlane");
        field.setAccessible(true);
        return (float[][]) field.get(texGen);
    }

    private static float[][] clonePlanes(org.soutalab.facet.vulkan.NativeTexGen texGen) throws Exception {
        float[][] planes = nativeEyePlanes(texGen);
        float[][] copy = new float[planes.length][];
        for (int i = 0; i < planes.length; i++) {
            copy[i] = planes[i].clone();
        }
        return copy;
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

    @Test
    void texEnvAndTexGenLandOnTheTableActiveUnitNotTheStaleGlsmUnit() throws Exception {
        // Single-table mode: GlStateManager.setActiveTexture moves only
        // RenderStateTable's unit, leaving the GLSM context unit stale.
        // A texenv write while unit 1 is active must land on unit 1 in
        // the seat and its NativeTextureEnvironment mirror, not corrupt
        // unit 0, and the getter must answer for unit 1.
        var table = org.soutalab.facet.vulkan.lane2.RenderStateTable.current();
        assumeTrue(org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE,
                "the manager route owns the unit only in single-table mode");
        var nativeEnv = org.soutalab.facet.vulkan.NativeTextureEnvironment.current();
        var nativeTexGen = org.soutalab.facet.vulkan.NativeTexGen.current();
        int savedTableUnit = table.activeTextureUnit();
        int savedCtxUnit = GLStateManager.getActiveTextureUnit();
        int[] savedNativeCombine = {nativeEnv.unitParameter(0, GL13.GL_COMBINE_RGB),
                nativeEnv.unitParameter(1, GL13.GL_COMBINE_RGB)};
        int[] savedGlsmCombine = {GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                GLStateManager.ctx().textures.getTexEnvState(1).combineRgb};
        float[][] savedGlsmColor = new float[2][4];
        float[][] savedNativeColor = new float[2][4];
        for (int unit = 0; unit < 2; unit++) {
            var envState = GLStateManager.ctx().textures.getTexEnvState(unit);
            savedGlsmColor[unit] = new float[] {envState.envColorR, envState.envColorG,
                    envState.envColorB, envState.envColorA};
            for (int c = 0; c < 4; c++) {
                savedNativeColor[unit][c] = nativeEnv.unitColorComponent(unit, c);
            }
        }
        int[] savedNativeTexGenModes = nativeModes(nativeTexGen).clone();
        try {
            // Seed both units alike with the context unit matching, so
            // the seeding itself cannot hide a wrong-unit write.
            for (int unit = 0; unit < 2; unit++) {
                table.setActiveTextureUnit(unit);
                GLStateManager.ctx().activeTextureUnit.setValue(unit);
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, GL11.GL_MODULATE);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                        FloatBuffer.wrap(new float[] {0, 0, 0, 0}));
                GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_EYE_LINEAR);
            }
            DirectGlExecutor.EXECUTOR.getError();

            // The manager route selects unit 1; the context unit stays 0.
            table.setActiveTextureUnit(1);
            GLStateManager.ctx().activeTextureUnit.setValue(0);

            // Float-buffer scalar form (the route that exposed this).
            assertTrue(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                    FloatBuffer.wrap(new float[] {GL13.GL_REPLACE})));
            assertEquals(GL13.GL_REPLACE,
                    GLStateManager.ctx().textures.getTexEnvState(1).combineRgb,
                    "float-buffer scalar lands on the active unit");
            assertEquals(GL11.GL_MODULATE,
                    GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                    "unit 0 is not corrupted by a unit-1 write");
            assertEquals(GL13.GL_REPLACE, nativeEnv.unitParameter(1, GL13.GL_COMBINE_RGB),
                    "the native mirror lands on the same unit");
            assertEquals(GL11.GL_MODULATE, nativeEnv.unitParameter(0, GL13.GL_COMBINE_RGB),
                    "the native mirror does not corrupt unit 0");
            assertEquals(GL13.GL_REPLACE,
                    GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB),
                    "the getter answers for the active unit");

            // Scalar int form, context unit stale again.
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                    GL13.GL_INTERPOLATE));
            assertEquals(GL13.GL_INTERPOLATE,
                    GLStateManager.ctx().textures.getTexEnvState(1).combineRgb,
                    "scalar int lands on the active unit");
            assertEquals(GL11.GL_MODULATE,
                    GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                    "unit 0 still untouched");

            // Env colour buffer form derives the same unit.
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            assertTrue(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                    FloatBuffer.wrap(new float[] {0.25f, 0.5f, 0.75f, 1.0f})));
            assertEquals(0.25f, GLStateManager.ctx().textures.getTexEnvState(1).envColorR,
                    "env colour lands on the active unit");
            assertEquals(0.0f, GLStateManager.ctx().textures.getTexEnvState(0).envColorR,
                    "unit 0 colour untouched");
            assertEquals(0.25f, nativeEnv.unitColorComponent(1, 0),
                    "the native colour mirror lands on the same unit");

            // Texgen state is per-unit too.
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            assertTrue(GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE,
                    GL11.GL_SPHERE_MAP));
            assertEquals(GL11.GL_SPHERE_MAP,
                    GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE),
                    "texgen lands on and reads from the active unit");
            table.setActiveTextureUnit(0);
            assertEquals(GL11.GL_EYE_LINEAR,
                    GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE),
                    "unit 0 texgen untouched");
            table.setActiveTextureUnit(1);

            // A refused call moves neither state nor the stale unit.
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            assertFalse(GLSMTexEnvGen.glTexEnvi(BAD, GL13.GL_COMBINE_RGB, GL11.GL_MODULATE));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the refusal still records its error");
            assertEquals(0, GLStateManager.getActiveTextureUnit(),
                    "a refused call does not sync the context unit");
            assertEquals(GL13.GL_INTERPOLATE,
                    GLStateManager.ctx().textures.getTexEnvState(1).combineRgb,
                    "a refused call moves no state");
        } finally {
            for (int unit = 0; unit < 2; unit++) {
                table.setActiveTextureUnit(unit);
                GLStateManager.ctx().activeTextureUnit.setValue(unit);
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                        savedGlsmCombine[unit]);
                GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                        FloatBuffer.wrap(savedGlsmColor[unit].clone()));
                nativeEnv.parameter(unit, GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                        savedNativeCombine[unit]);
                nativeEnv.color(unit, GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                        savedNativeColor[unit][0], savedNativeColor[unit][1],
                        savedNativeColor[unit][2], savedNativeColor[unit][3]);
            }
            System.arraycopy(savedNativeTexGenModes, 0, nativeModes(nativeTexGen), 0,
                    savedNativeTexGenModes.length);
            table.setActiveTextureUnit(savedTableUnit);
            GLStateManager.ctx().activeTextureUnit.setValue(savedCtxUnit);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void activeUnitProducersMoveTheTableUnitTexEnvDerivesFrom() {
        // The seat derives its unit from RenderStateTable in single-table
        // mode, so every executing producer of the active unit must move
        // the table, not only the GLSM context: raw glActiveTexture (the
        // funnel for the capture dispatch and display-list replay) left
        // the table at 0, and the next texenv write landed on unit 0
        // while the caller believed unit 1 was active. A compiled
        // selection moves nothing until replay.
        var table = org.soutalab.facet.vulkan.lane2.RenderStateTable.current();
        assumeTrue(org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE,
                "the table owns the unit only in single-table mode");
        var nativeEnv = org.soutalab.facet.vulkan.NativeTextureEnvironment.current();
        int savedTableUnit = table.activeTextureUnit();
        int savedCtxUnit = GLStateManager.getActiveTextureUnit();
        int[] savedGlsmCombine = {GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                GLStateManager.ctx().textures.getTexEnvState(1).combineRgb};
        int[] savedNativeCombine = {nativeEnv.unitParameter(0, GL13.GL_COMBINE_RGB),
                nativeEnv.unitParameter(1, GL13.GL_COMBINE_RGB)};
        try {
            for (int unit = 0; unit < 2; unit++) {
                table.setActiveTextureUnit(unit);
                GLStateManager.ctx().activeTextureUnit.setValue(unit);
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                        GL11.GL_MODULATE);
            }
            table.setActiveTextureUnit(0);
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            DirectGlExecutor.EXECUTOR.getError();

            // Raw producer: both stores move, texenv lands on unit 1.
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            assertEquals(1, table.activeTextureUnit(),
                    "glActiveTexture moves the table unit in single-table mode");
            assertEquals(1, GLStateManager.getActiveTextureUnit());
            assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                    GL13.GL_REPLACE));
            assertEquals(GL13.GL_REPLACE,
                    GLStateManager.ctx().textures.getTexEnvState(1).combineRgb,
                    "texenv after glActiveTexture(GL_TEXTURE1) lands on unit 1");
            assertEquals(GL11.GL_MODULATE,
                    GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                    "unit 0 untouched");

            // Reselection heals a stale table even when the context
            // already holds the unit (the cache gate must not skip it).
            table.setActiveTextureUnit(0);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            assertEquals(1, table.activeTextureUnit(),
                    "reselecting the held unit still syncs the table");

            // COMPILE-only: selection and texenv record, nothing moves;
            // replay applies both, in order, to unit 0.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                    GL13.GL_INTERPOLATE);
            DisplayListManager.glEndList();
            assertEquals(1, table.activeTextureUnit(),
                    "a COMPILE-only selection does not move the table yet");
            assertEquals(GL11.GL_MODULATE,
                    GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                    "a COMPILE-only texenv does not execute yet");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(0, table.activeTextureUnit(),
                    "replay of ACTIVE_TEXTURE moves the table unit");
            assertEquals(0, GLStateManager.getActiveTextureUnit());
            assertEquals(GL13.GL_INTERPOLATE,
                    GLStateManager.ctx().textures.getTexEnvState(0).combineRgb,
                    "replayed texenv lands on the replayed unit");
            assertEquals(GL13.GL_REPLACE,
                    GLStateManager.ctx().textures.getTexEnvState(1).combineRgb,
                    "unit 1 untouched by the replay");

            // COMPILE_AND_EXECUTE: moves at once, and again on replay.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            DisplayListManager.glEndList();
            assertEquals(1, table.activeTextureUnit(),
                    "COMPILE_AND_EXECUTE selection moves the table at once");
            table.setActiveTextureUnit(0);
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(1, table.activeTextureUnit(),
                    "replaying the COMPILE_AND_EXECUTE selection moves it again");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
        } finally {
            for (int unit = 0; unit < 2; unit++) {
                table.setActiveTextureUnit(unit);
                GLStateManager.ctx().activeTextureUnit.setValue(unit);
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                        savedGlsmCombine[unit]);
                nativeEnv.parameter(unit, GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB,
                        savedNativeCombine[unit]);
            }
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + savedTableUnit);
            GLStateManager.ctx().activeTextureUnit.setValue(savedCtxUnit);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void pausedUnitHelpersRestoreTheTableUnitNotTheStaleContextUnit() {
        // Single-table mode: the manager route moves only the table
        // unit, so table=1 with context=0 is the normal state. The
        // paused-unit helpers saved the context unit and restored
        // through glActiveTexture, writing the stale 0 back over the
        // table: after glBindTextureUnit / glBindMultiTextureEXT / a
        // non-2D server-state query on unit 2, texenv and binds landed
        // on unit 0 instead of the unit 1 the caller left active.
        var table = org.soutalab.facet.vulkan.lane2.RenderStateTable.current();
        assumeTrue(org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE,
                "the table owns the unit only in single-table mode");
        int savedTableUnit = table.activeTextureUnit();
        int savedCtxUnit = GLStateManager.getActiveTextureUnit();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        var unit2 = GLStateManager.ctx().textures.getTextureUnitBindings(2);
        int savedBinding = unit2.getBinding();
        int savedTarget = unit2.getTarget();
        try {
            GLStateManager.BYPASS_CACHE = false;
            DirectGlExecutor.EXECUTOR.getError();

            table.setActiveTextureUnit(1);
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            GLSMTextures.glBindTextureUnit(2, 0);
            assertEquals(1, table.activeTextureUnit(),
                    "glBindTextureUnit restores the table unit, not the stale context unit");
            assertEquals(1, GLStateManager.getActiveTextureUnit(),
                    "the restore also heals the context unit to the table unit");

            table.setActiveTextureUnit(1);
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            GLSMTextures.glBindMultiTextureEXT(GL13.GL_TEXTURE2, GL11.GL_TEXTURE_2D, 0);
            assertEquals(1, table.activeTextureUnit(),
                    "glBindMultiTextureEXT restores the table unit");

            // Non-2D slot forces the paused-unit read path.
            unit2.setBinding(savedBinding, GL12.GL_TEXTURE_3D);
            table.setActiveTextureUnit(1);
            GLStateManager.ctx().activeTextureUnit.setValue(0);
            GLSMTextures.getBoundTextureForServerState(2);
            assertEquals(1, table.activeTextureUnit(),
                    "the server-state query restores the table unit");

            // Invalid units are refused before any save/switch/restore.
            GLSMTextures.glBindTextureUnit(99, 0);
            GLSMTextures.glBindMultiTextureEXT(BAD, GL11.GL_TEXTURE_2D, 0);
            assertEquals(1, table.activeTextureUnit(),
                    "a refused unit moves neither table nor context");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
        } finally {
            unit2.setBinding(savedBinding, savedTarget);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + savedTableUnit);
            GLStateManager.ctx().activeTextureUnit.setValue(savedCtxUnit);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
