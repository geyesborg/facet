package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused lighting call records its GL_INVALID_ENUM, not just the
 * refusal: an invalid face/light, an undefined pname, a vector pname in
 * a scalar form and an invalid glColorMaterial pair are all
 * GL_INVALID_ENUM with state and generation unchanged in both cache
 * modes. The GLSM lighting guards returned silently, so glGetError
 * reported GL_NO_ERROR for calls GL errors on. Display lists follow the
 * GLSM convention: the command is recorded before validation, a
 * COMPILE-only refusal errors on replay (not at compile time), and
 * COMPILE_AND_EXECUTE errors at once and again on replay; getters are
 * immediate queries and error even during GL_COMPILE. An invalid
 * GL_LIGHT_MODEL_COLOR_CONTROL value and a buffer short of its pname's
 * components are refused the same way, with no state/generation movement.
 */
final class GLSMLightingRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int BAD = 0x1234;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780228;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void setterRefusalsRecordInvalidEnumInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        float shininess = GLStateManager.ctx().frontMaterial.shininess;
        float backShininess = GLStateManager.ctx().backMaterial.shininess;
        float cutoff = GLStateManager.ctx().lightDataStates[7].spotCutoff;
        int colorFace = GLStateManager.ctx().colorMaterialFace.getValue();
        int colorMode = GLStateManager.ctx().colorMaterialParameter.getValue();
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMLighting.glMaterialf(GL11.GL_FRONT, GL11.GL_SHININESS, 32.0f);
                DirectGlExecutor.EXECUTOR.getError();
                int generation = GLSMLighting.getLightingGeneration();

                GLSMLighting.glMaterial(GL11.GL_FRONT, BAD, FloatBuffer.wrap(new float[] {1, 2, 3, 4}));
                assertInvalidEnum("undefined material pname, float buffer", bypass);
                GLSMLighting.glMaterial(BAD, GL11.GL_AMBIENT, IntBuffer.wrap(new int[] {1, 2, 3, 4}));
                assertInvalidEnum("invalid material face, int buffer", bypass);
                GLSMLighting.glMaterialf(GL11.GL_FRONT, GL11.GL_AMBIENT, 64.0f);
                assertInvalidEnum("vector pname in glMaterialf", bypass);
                GLSMLighting.glMateriali(GL11.GL_FRONT, BAD, 64);
                assertInvalidEnum("undefined pname in glMateriali (delegates once)", bypass);
                GLSMLighting.glLight(GL11.GL_LIGHT0 + 8, GL11.GL_AMBIENT,
                        FloatBuffer.wrap(new float[] {1, 2, 3, 4}));
                assertInvalidEnum("invalid light, float buffer", bypass);
                GLSMLighting.glLight(GL11.GL_LIGHT0, BAD, IntBuffer.wrap(new int[] {1, 2, 3, 4}));
                assertInvalidEnum("undefined light pname, int buffer", bypass);
                GLSMLighting.glLightf(GL11.GL_LIGHT0, GL11.GL_POSITION, 1.0f);
                assertInvalidEnum("vector pname in glLightf", bypass);
                GLSMLighting.glLighti(GL11.GL_LIGHT0 - 1, GL11.GL_SPOT_EXPONENT, 1);
                assertInvalidEnum("invalid light in glLighti", bypass);
                GLSMLighting.glLightModel(BAD, FloatBuffer.wrap(new float[] {1, 2, 3, 4}));
                assertInvalidEnum("undefined light-model pname, float buffer", bypass);
                GLSMLighting.glLightModel(BAD, IntBuffer.wrap(new int[] {1, 2, 3, 4}));
                assertInvalidEnum("undefined light-model pname, int buffer", bypass);
                GLSMLighting.glLightModelf(GL11.GL_LIGHT_MODEL_AMBIENT, 1.0f);
                assertInvalidEnum("vector pname in glLightModelf", bypass);
                GLSMLighting.glLightModeli(BAD, 1);
                assertInvalidEnum("undefined pname in glLightModeli", bypass);
                GLSMLighting.glColorMaterial(GL11.GL_FRONT, GL11.GL_SHININESS);
                assertInvalidEnum("invalid glColorMaterial mode", bypass);
                GLSMLighting.glColorMaterial(BAD, GL11.GL_AMBIENT_AND_DIFFUSE);
                assertInvalidEnum("invalid glColorMaterial face", bypass);

                assertEquals(generation, GLSMLighting.getLightingGeneration(),
                        "recording the error must not move generation (BYPASS_CACHE=" + bypass + ")");
                assertEquals(32.0f, GLStateManager.ctx().frontMaterial.shininess, 1e-6f,
                        "recording the error must not move shininess (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
            }
            // Valid boundary values still land and record no error:
            // GL_FRONT_AND_BACK is a setter face, GL_LIGHT7 the last light.
            GLStateManager.BYPASS_CACHE = false;
            GLSMLighting.glMaterialf(GL11.GL_FRONT_AND_BACK, GL11.GL_SHININESS, 16.0f);
            GLSMLighting.glLightf(GL11.GL_LIGHT7, GL11.GL_SPOT_CUTOFF, 180.0f);
            GLSMLighting.glColorMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT_AND_DIFFUSE);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid lighting calls record no error");
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            GLStateManager.ctx().frontMaterial.shininess = shininess;
            GLStateManager.ctx().backMaterial.shininess = backShininess;
            GLStateManager.ctx().lightDataStates[7].spotCutoff = cutoff;
            GLSMLighting.glColorMaterial(colorFace, colorMode);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void getterRefusalsRecordInvalidEnumAndLeaveBufferUntouched() {
        DirectGlExecutor.EXECUTOR.getError();
        FloatBuffer floats = FloatBuffer.wrap(new float[] {7.0f, 7.0f, 7.0f, 7.0f});
        GLSMLighting.glGetMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "GL_FRONT_AND_BACK is not a getter face");
        GLSMLighting.glGetMaterial(GL11.GL_FRONT, BAD, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "undefined glGetMaterial pname records GL_INVALID_ENUM");
        GLSMLighting.glGetLight(GL11.GL_LIGHT0 + 8, GL11.GL_AMBIENT, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "invalid glGetLight light records GL_INVALID_ENUM");
        GLSMLighting.glGetLight(GL11.GL_LIGHT0, BAD, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "undefined glGetLight pname records GL_INVALID_ENUM");
        for (int i = 0; i < 4; i++) {
            assertEquals(7.0f, floats.get(i), 1e-6f, "refused getters leave the buffer untouched");
        }
        IntBuffer ints = IntBuffer.wrap(new int[] {7});
        GLSMLighting.glGetMaterial(BAD, GL11.GL_SHININESS, ints);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "invalid int glGetMaterial face records GL_INVALID_ENUM");
        GLSMLighting.glGetLight(GL11.GL_LIGHT0 - 1, GL11.GL_SPOT_EXPONENT, ints);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "invalid int glGetLight light records GL_INVALID_ENUM");
        assertEquals(7, ints.get(0), "refused int getters leave the buffer untouched");
        // GL_AMBIENT_AND_DIFFUSE is a setter pname, not a getter pname.
        GLSMLighting.glGetMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT_AND_DIFFUSE, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "glGetMaterial(GL_AMBIENT_AND_DIFFUSE) records GL_INVALID_ENUM");
        GLSMLighting.glGetMaterial(GL11.GL_BACK, GL11.GL_AMBIENT_AND_DIFFUSE, ints);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "int glGetMaterial(GL_AMBIENT_AND_DIFFUSE) records GL_INVALID_ENUM");
        // Null and short output buffers refuse GL_INVALID_VALUE instead of
        // throwing, and a short buffer is not partially written.
        GLSMLighting.glGetLight(GL11.GL_LIGHT0, GL11.GL_AMBIENT, (FloatBuffer) null);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "null glGetLight buffer records GL_INVALID_VALUE");
        GLSMLighting.glGetMaterial(GL11.GL_FRONT, GL11.GL_SHININESS, (IntBuffer) null);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "null glGetMaterial buffer records GL_INVALID_VALUE");
        FloatBuffer shortFloats = FloatBuffer.wrap(new float[] {7.0f, 7.0f, 7.0f});
        GLSMLighting.glGetLight(GL11.GL_LIGHT7, GL11.GL_POSITION, shortFloats);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "glGetLight buffer short of 4 records GL_INVALID_VALUE");
        IntBuffer shortInts = IntBuffer.wrap(new int[] {7, 7});
        GLSMLighting.glGetMaterial(GL11.GL_BACK, GL11.GL_COLOR_INDEXES, shortInts);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "glGetMaterial buffer short of 3 records GL_INVALID_VALUE");
        for (int i = 0; i < 3; i++) {
            assertEquals(7.0f, shortFloats.get(i), 1e-6f, "short-buffer refusal writes nothing");
        }
        assertEquals(7, shortInts.get(0), "short int-buffer refusal writes nothing");
        assertEquals(7, shortInts.get(1), "short int-buffer refusal writes nothing");
        // Enum refusal wins over a null buffer, both orders of wrongness.
        GLSMLighting.glGetLight(GL11.GL_LIGHT0 + 8, GL11.GL_AMBIENT, (FloatBuffer) null);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "invalid light with null buffer records GL_INVALID_ENUM");
        GLSMLighting.glGetMaterial(GL11.GL_FRONT, BAD, (IntBuffer) null);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "undefined pname with null buffer records GL_INVALID_ENUM");
        // Valid boundary queries still answer and record no error:
        // GL_LIGHT7, GL_BACK, a 1-component and a 3-component pname.
        FloatBuffer one = FloatBuffer.allocate(1);
        GLSMLighting.glGetLight(GL11.GL_LIGHT7, GL11.GL_SPOT_CUTOFF, one);
        // Heap buffers included: the vector writes must answer them, not
        // write through a native address a heap buffer does not have.
        GLSMLighting.glGetMaterial(GL11.GL_BACK, GL11.GL_COLOR_INDEXES, FloatBuffer.allocate(3));
        GLSMLighting.glGetLight(GL11.GL_LIGHT0, GL11.GL_AMBIENT, FloatBuffer.allocate(4));
        GLSMLighting.glGetLight(GL11.GL_LIGHT0, GL11.GL_SPOT_DIRECTION, FloatBuffer.allocate(3));
        GLSMLighting.glGetMaterial(GL11.GL_FRONT, GL11.GL_DIFFUSE, FloatBuffer.allocate(4));
        GLSMLighting.glGetMaterial(GL11.GL_FRONT, GL11.GL_SHININESS, IntBuffer.allocate(1));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "valid getter boundaries record no error");
    }

    @Test
    void compileTimeRefusalsErrorOnReplayNotAtCompileTime() {
        int generation = GLSMLighting.getLightingGeneration();
        DirectGlExecutor.EXECUTOR.getError();
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMLighting.glMaterialf(GL11.GL_FRONT, BAD, 64.0f);
        DisplayListManager.glEndList();
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "a COMPILE-only refusal records no error at compile time");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the compiled refusal records GL_INVALID_ENUM");
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "the replayed refusal moves no generation");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMLighting.glLightf(GL11.GL_LIGHT0 + 8, GL11.GL_SPOT_EXPONENT, 1.0f);
        GLSMLighting.glColorMaterial(BAD, BAD);
        GLSMLighting.glLightModeli(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, 12345);
        DisplayListManager.glEndList();
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "compiled light/color-material/colour-control refusals are silent at compile time");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replaying them records GL_INVALID_ENUM");
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "the replayed refusals move no generation");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMLighting.glMaterialf(GL11.GL_FRONT, BAD, 64.0f);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "COMPILE_AND_EXECUTE records the refusal error at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the COMPILE_AND_EXECUTE refusal records its error again");
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "neither execution nor replay of a refusal moves generation");
    }

    @Test
    void getterRefusalsErrorEvenDuringCompile() {
        DirectGlExecutor.EXECUTOR.getError();
        FloatBuffer floats = FloatBuffer.wrap(new float[] {7.0f, 7.0f, 7.0f, 7.0f});
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMLighting.glGetMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "a refused getter errors at once, even during GL_COMPILE");
        GLSMLighting.glGetLight(GL11.GL_LIGHT0 + 8, GL11.GL_AMBIENT, floats);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "a refused light getter errors at once, even during GL_COMPILE");
        DisplayListManager.glEndList();
        for (int i = 0; i < 4; i++) {
            assertEquals(7.0f, floats.get(i), 1e-6f, "refused getters leave the buffer untouched");
        }
    }

    @Test
    void invalidColorControlValuesRecordInvalidEnumInEverySpelling() {
        int colorControl = GLStateManager.ctx().lightModel.colorControl;
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMLighting.glLightModeli(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, GL12.GL_SINGLE_COLOR);
                DirectGlExecutor.EXECUTOR.getError();
                int generation = GLSMLighting.getLightingGeneration();

                GLSMLighting.glLightModeli(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, 12345);
                assertInvalidEnum("invalid colour control, glLightModeli", bypass);
                GLSMLighting.glLightModelf(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, Float.NaN);
                assertInvalidEnum("NaN colour control, glLightModelf", bypass);
                GLSMLighting.glLightModelf(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, 12345.0f);
                assertInvalidEnum("invalid colour control, glLightModelf", bypass);
                GLSMLighting.glLightModel(GL12.GL_LIGHT_MODEL_COLOR_CONTROL,
                        FloatBuffer.wrap(new float[] {12345.0f}));
                assertInvalidEnum("invalid colour control, float buffer", bypass);
                GLSMLighting.glLightModel(GL12.GL_LIGHT_MODEL_COLOR_CONTROL,
                        IntBuffer.wrap(new int[] {12345}));
                assertInvalidEnum("invalid colour control, int buffer", bypass);

                assertEquals(GL12.GL_SINGLE_COLOR, GLStateManager.ctx().lightModel.colorControl,
                        "refused colour control leaves the state standing (BYPASS_CACHE=" + bypass + ")");
                assertEquals(generation, GLSMLighting.getLightingGeneration(),
                        "refused colour control moves no generation (BYPASS_CACHE=" + bypass + ")");
            }
            // The valid neighbour still lands in every spelling.
            GLStateManager.BYPASS_CACHE = false;
            GLSMLighting.glLightModel(GL12.GL_LIGHT_MODEL_COLOR_CONTROL,
                    FloatBuffer.wrap(new float[] {(float) GL12.GL_SEPARATE_SPECULAR_COLOR}));
            assertEquals(GL12.GL_SEPARATE_SPECULAR_COLOR, GLStateManager.ctx().lightModel.colorControl,
                    "valid colour control still lands");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid colour control records no error");
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            GLSMLighting.glLightModeli(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, colorControl);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void shortBuffersRecordInvalidValueAndMoveNothing() {
        int generation = GLSMLighting.getLightingGeneration();
        DirectGlExecutor.EXECUTOR.getError();
        for (int count = 0; count < 4; count++) {
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_AMBIENT, FloatBuffer.allocate(count));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "material colour buffer of " + count + " records GL_INVALID_VALUE");
            GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, IntBuffer.allocate(count));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "light position buffer of " + count + " records GL_INVALID_VALUE");
            GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, FloatBuffer.allocate(count));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "light-model ambient buffer of " + count + " records GL_INVALID_VALUE");
        }
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_SPOT_DIRECTION, FloatBuffer.allocate(2));
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "spot-direction buffer short of 3 records GL_INVALID_VALUE");
        GLSMLighting.glLightModel(GL12.GL_LIGHT_MODEL_COLOR_CONTROL, FloatBuffer.allocate(0));
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "empty colour-control buffer records GL_INVALID_VALUE");
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "short-buffer refusals move no generation");
    }

    private static void assertInvalidEnum(String what, boolean bypass) {
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                what + " records GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
    }
}
