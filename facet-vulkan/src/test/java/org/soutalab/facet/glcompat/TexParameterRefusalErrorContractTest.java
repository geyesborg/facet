package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.dsa.DSAARB;

/**
 * A refused texture-parameter enum records GL_INVALID_ENUM, not just the
 * refusal. The filter/wrap guard (#6809/#6811) left the parameter
 * unchanged on every manager route but returned silently, so glGetError
 * reported GL_NO_ERROR; the array glTexParameterIiv/Iuiv route was not
 * guarded at all and recorded the undefined value in the executor.
 * Display lists record before validation: a COMPILE-only refusal errors
 * on replay, COMPILE_AND_EXECUTE errors at once and again on replay.
 * Reselecting the cached value is not a refusal and records no error.
 */
class TexParameterRefusalErrorContractTest {

    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_3D = 0x806F;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    private static final int GL_TEXTURE_WRAP_S = 0x2802;
    private static final int GL_TEXTURE_WRAP_R = 0x8072;
    private static final int GL_NEAREST = 0x2600;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_NEAREST_MIPMAP_LINEAR = 0x2702;
    private static final int GL_REPEAT = 0x2901;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int BOGUS = 0x1234;
    // Id no other test in this module compiles (code-search unique).
    private static final int LIST_ID = 791311;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static int error() {
        return DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void managerRefusalsRecordInvalidEnumAndMoveNoState() {
        GLSMTextures.glActiveTexture(GL_TEXTURE0);
        int tex = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            error();

            // Reselecting the cached value is a cache hit, not a refusal.
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            assertEquals(GL11.GL_NO_ERROR, error(),
                    "reselecting the cached wrap mode records no error");

            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, BOGUS);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "scalar int refusal records GL_INVALID_ENUM");
            GLSMTextures.glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, BOGUS);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "scalar float refusal records GL_INVALID_ENUM");
            // A mipmap filter is defined for minification only.
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER,
                    GL_NEAREST_MIPMAP_LINEAR);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "mipmap magnification filter records GL_INVALID_ENUM");

            IntBuffer intParams = IntBuffer.wrap(new int[] {BOGUS});
            GLSMTextures.glTexParameter(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, intParams);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "vector int refusal records GL_INVALID_ENUM");
            assertEquals(BOGUS, intParams.get(0),
                    "a refused vector call does not write the caller's buffer");
            FloatBuffer floatParams = FloatBuffer.wrap(new float[] {BOGUS});
            GLSMTextures.glTexParameter(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, floatParams);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "vector float refusal records GL_INVALID_ENUM");
            assertEquals((float) BOGUS, floatParams.get(0), 0.0f,
                    "a refused float vector call does not write the caller's buffer");

            GLStateManager.glTexParameteriv(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S,
                    new int[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "array int refusal records GL_INVALID_ENUM");
            GLStateManager.glTexParameterfv(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S,
                    new float[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "array float refusal records GL_INVALID_ENUM");
            GLStateManager.glTexParameterIiv(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S,
                    new int[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "array Iiv refusal records GL_INVALID_ENUM");
            GLStateManager.glTexParameterIuiv(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S,
                    new int[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "array Iuiv refusal records GL_INVALID_ENUM");

            // Empty vector forms are no-ops, never a throw or an error.
            GLSMTextures.glTexParameter(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S,
                    IntBuffer.wrap(new int[0]));
            GLStateManager.glTexParameterIiv(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, new int[0]);
            assertEquals(GL11.GL_NO_ERROR, error(),
                    "empty vector forms record no error");

            assertEquals(GL_LINEAR,
                    GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER),
                    "refusals leave the minification filter standing");
            assertEquals(GL_REPEAT,
                    GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S),
                    "refusals leave the wrap mode standing");

            // Defined values still land and record no error.
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                    GL_NEAREST_MIPMAP_LINEAR);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            assertEquals(GL11.GL_NO_ERROR, error(), "valid calls record no error");
            assertEquals(GL_NEAREST_MIPMAP_LINEAR,
                    GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER));
        } finally {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(tex);
        }
    }

    @Test
    void dsaRefusalsRecordInvalidEnumAndMoveNoState() {
        int tex = GLSMTextures.glCreateTextures(GL_TEXTURE_3D);
        try {
            DSAARB dsa = new DSAARB();
            GLStateManager.glTextureParameteri(tex, GL_TEXTURE_WRAP_R, GL_REPEAT);
            error();

            GLStateManager.glTextureParameteri(tex, GL_TEXTURE_WRAP_R, BOGUS);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSA scalar int refusal records GL_INVALID_ENUM");
            GLStateManager.glTextureParameterf(tex, GL_TEXTURE_WRAP_R, BOGUS);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSA scalar float refusal records GL_INVALID_ENUM");
            int[] intParams = {BOGUS};
            GLStateManager.glTextureParameteriv(tex, GL_TEXTURE_WRAP_R, intParams);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSA vector int refusal records GL_INVALID_ENUM");
            assertEquals(BOGUS, intParams[0],
                    "a refused DSA vector call does not write the caller's array");
            GLStateManager.glTextureParameterfv(tex, GL_TEXTURE_WRAP_R,
                    new float[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSA vector float refusal records GL_INVALID_ENUM");
            GLStateManager.glTextureParameterIiv(tex, GL_TEXTURE_WRAP_R,
                    new int[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSA Iiv refusal records GL_INVALID_ENUM");
            GLStateManager.glTextureParameterIuiv(tex, GL_TEXTURE_WRAP_R,
                    new int[] {BOGUS});
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSA Iuiv refusal records GL_INVALID_ENUM");
            dsa.texParameteriv(tex, GL_TEXTURE_3D, GL_TEXTURE_WRAP_R,
                    IntBuffer.wrap(new int[] {BOGUS}));
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSAARB vector refusal records GL_INVALID_ENUM");
            dsa.texParameteri(tex, GL_TEXTURE_3D, GL_TEXTURE_WRAP_R, BOGUS);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "DSAARB scalar refusal records GL_INVALID_ENUM");

            assertEquals(GL_REPEAT, dsa.getTexParameteri(tex, GL_TEXTURE_3D,
                    GL_TEXTURE_WRAP_R), "DSA refusals leave the wrap mode standing");

            GLStateManager.glTextureParameteri(tex, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
            assertEquals(GL11.GL_NO_ERROR, error(), "a valid DSA call records no error");
            assertEquals(GL_CLAMP_TO_EDGE,
                    dsa.getTexParameteri(tex, GL_TEXTURE_3D, GL_TEXTURE_WRAP_R));
        } finally {
            GLSMTextures.glDeleteTextures(tex);
        }
    }

    @Test
    void displayListRefusalsErrorOnReplayNotAtCompile() {
        GLSMTextures.glActiveTexture(GL_TEXTURE0);
        int tex = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            error();

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, BOGUS);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, error(),
                    "a COMPILE-only refusal records no error at compile time");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "replaying a compiled refusal records GL_INVALID_ENUM");
            assertEquals(GL_REPEAT,
                    GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S),
                    "replaying a compiled refusal does not install the refused value");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMTextures.glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, BOGUS);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "COMPILE_AND_EXECUTE records the refusal error at once");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_ENUM, error(),
                    "replaying the COMPILE_AND_EXECUTE refusal records its error again");
            assertEquals(GL_REPEAT,
                    GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S),
                    "the refused value never lands");
        } finally {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(tex);
        }
    }
}
