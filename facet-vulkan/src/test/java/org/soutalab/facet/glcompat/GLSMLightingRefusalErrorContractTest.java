package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused lighting call records its GL_INVALID_ENUM, not just the
 * refusal: an invalid face/light, an undefined pname, a vector pname in
 * a scalar form and an invalid glColorMaterial pair are all
 * GL_INVALID_ENUM with state and generation unchanged in both cache
 * modes. The GLSM lighting guards returned silently, so glGetError
 * reported GL_NO_ERROR for calls GL errors on. A refusal while merely
 * compiling a display list records nothing and is not replayed.
 */
final class GLSMLightingRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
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
    }

    @Test
    void compileTimeRefusalsRecordNothingAndDoNotReplay() {
        int generation = GLSMLighting.getLightingGeneration();
        DirectGlExecutor.EXECUTOR.getError();
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMLighting.glMaterialf(GL11.GL_FRONT, BAD, 64.0f);
        GLSMLighting.glLightf(GL11.GL_LIGHT0 + 8, GL11.GL_SPOT_EXPONENT, 1.0f);
        GLSMLighting.glColorMaterial(BAD, BAD);
        DisplayListManager.glEndList();
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "a refused call dropped at compile time records no error");
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "compiled refusals must not replay");
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying a list with no refused calls records no error");
    }

    private static void assertInvalidEnum(String what, boolean bypass) {
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                what + " records GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
    }
}
