package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * An undefined scalar texenv value is refused with its GL error, not
 * stored: the seat validated target and pname but wrote any param
 * into the tracked state, bumped the fragment generation and
 * mirrored it, so glGetError reported GL_NO_ERROR and the getter
 * handed the undefined value back. Enum-valued pnames record
 * GL_INVALID_ENUM (DOT3 forms are combine-RGB only, colour operands
 * are not alpha operands, crossbar sources GL_TEXTURE0..31 stay
 * defined), the scale pnames accept only 1/2/4 and otherwise record
 * GL_INVALID_VALUE, and COORD_REPLACE takes GL_TRUE/GL_FALSE. Every
 * spelling (scalar int/float, int/float buffer) refuses the same
 * way in both cache modes, with state, mirror and generation
 * unchanged; a compiled refusal errors on replay, not at compile
 * time, and compile-and-execute errors at once and again on replay.
 */
final class TexEnvScalarValueRefusalContractTest {

    private static final int BAD = 0x1234;
    private static final int GL_POINT_SPRITE = 0x8861;
    private static final int GL_COORD_REPLACE = 0x8862;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780241;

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
    void undefinedEnumValuesRefuseInEverySpellingAndCacheMode() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        int savedMode = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
        int savedCombineAlpha = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_ALPHA);
        int savedOperandAlpha = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_OPERAND0_ALPHA);
        int savedCombineRgb = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB);
        int savedSource0Rgb = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB);
        int unit = GLStateManager.getActiveTextureUnit();
        int savedNativeMode = org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                .unitParameter(unit, GL11.GL_TEXTURE_ENV_MODE);
        int savedNativeCombineRgb = org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                .unitParameter(unit, GL13.GL_COMBINE_RGB);
        int savedNativeSource0Rgb = org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                .unitParameter(unit, GL13.GL_SOURCE0_RGB);
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE));
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL13.GL_COMBINE_ALPHA, GL11.GL_MODULATE));
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL13.GL_OPERAND0_ALPHA, GL11.GL_SRC_ALPHA));
                DirectGlExecutor.EXECUTOR.getError();
                long generation = GLStateManager.ctx().fragmentGeneration;

                assertFalse(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL11.GL_TEXTURE_ENV_MODE, BAD));
                assertError(GL11.GL_INVALID_ENUM, "undefined env mode, scalar int", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV,
                        GL13.GL_COMBINE_RGB, BAD));
                assertError(GL11.GL_INVALID_ENUM, "undefined combine RGB, scalar float", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL13.GL_COMBINE_ALPHA, GL13.GL_DOT3_RGBA));
                assertError(GL11.GL_INVALID_ENUM, "DOT3 is not a combine-alpha form", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL13.GL_SOURCE0_RGB, BAD));
                assertError(GL11.GL_INVALID_ENUM, "undefined source, scalar int", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV,
                        GL13.GL_OPERAND0_RGB, IntBuffer.wrap(new int[] {BAD})));
                assertError(GL11.GL_INVALID_ENUM, "undefined operand, int buffer", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV,
                        GL13.GL_OPERAND0_ALPHA, FloatBuffer.wrap(new float[] {GL11.GL_SRC_COLOR})));
                assertError(GL11.GL_INVALID_ENUM, "colour operand is not an alpha operand", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnvi(GL_POINT_SPRITE, GL_COORD_REPLACE, 2));
                assertError(GL11.GL_INVALID_ENUM, "COORD_REPLACE takes GL_TRUE/GL_FALSE", bypass);
                // A fractional float must not truncate into a defined
                // enum: GL_MODULATE + 0.5f is not GL_MODULATE, and the
                // mirror rounding it elsewhere must never get the call.
                assertFalse(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV,
                        GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE + 0.5f));
                assertError(GL11.GL_INVALID_ENUM, "fractional env mode, scalar float", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV,
                        GL13.GL_COMBINE_RGB, FloatBuffer.wrap(new float[] {GL11.GL_REPLACE + 0.5f})));
                assertError(GL11.GL_INVALID_ENUM, "fractional combine RGB, float buffer", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV,
                        GL11.GL_TEXTURE_ENV_MODE, 3.0e9f));
                assertError(GL11.GL_INVALID_ENUM, "env mode beyond int range, scalar float", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnvf(GL_POINT_SPRITE, GL_COORD_REPLACE, 0.5f));
                assertError(GL11.GL_INVALID_ENUM, "fractional COORD_REPLACE, scalar float", bypass);
                assertFalse(GLSMTexEnvGen.glTexEnv(GL_POINT_SPRITE, GL_COORD_REPLACE,
                        FloatBuffer.wrap(new float[] {0.5f})));
                assertError(GL11.GL_INVALID_ENUM, "fractional COORD_REPLACE, float buffer", bypass);

                // An undefined pname still wins over an undefined value.
                assertFalse(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, BAD, BAD));
                assertError(GL11.GL_INVALID_ENUM, "undefined pname with undefined value", bypass);

                assertEquals(GL11.GL_MODULATE, GLSMTexEnvGen.glGetTexEnvi(
                        GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                        "a refused value must not move the mode (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_MODULATE, GLSMTexEnvGen.glGetTexEnvi(
                        GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_ALPHA),
                        "a refused DOT3 must not move combine alpha (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_SRC_ALPHA, GLSMTexEnvGen.glGetTexEnvi(
                        GL11.GL_TEXTURE_ENV, GL13.GL_OPERAND0_ALPHA),
                        "a refused colour operand must not move operand alpha"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(generation, GLStateManager.ctx().fragmentGeneration,
                        "a refused value must not bump the fragment generation"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_MODULATE, org.soutalab.facet.vulkan
                        .NativeTextureEnvironment.current()
                        .unitParameter(unit, GL11.GL_TEXTURE_ENV_MODE),
                        "a refused value must not move the mirror (BYPASS_CACHE=" + bypass + ")");

                // Defined boundary values stay valid, crossbar sources included.
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL13.GL_COMBINE_RGB, GL13.GL_DOT3_RGBA));
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                        GL13.GL_SOURCE0_RGB, GL13.GL_TEXTURE0 + 31));
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL_POINT_SPRITE, GL_COORD_REPLACE, GL11.GL_TRUE));
                assertTrue(GLSMTexEnvGen.glTexEnvi(GL_POINT_SPRITE, GL_COORD_REPLACE, GL11.GL_FALSE));
                assertTrue(GLSMTexEnvGen.glTexEnvf(GL_POINT_SPRITE, GL_COORD_REPLACE, 1.0f));
                assertTrue(GLSMTexEnvGen.glTexEnvf(GL_POINT_SPRITE, GL_COORD_REPLACE, 0.0f));
                assertTrue(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV,
                        GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE));
                assertError(GL11.GL_NO_ERROR, "defined boundary values stay silent", bypass);
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_ALPHA, savedCombineAlpha);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_OPERAND0_ALPHA, savedOperandAlpha);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, savedCombineRgb);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB, savedSource0Rgb);
            org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                    .parameter(unit, GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedNativeMode);
            org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                    .parameter(unit, GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, savedNativeCombineRgb);
            org.soutalab.facet.vulkan.NativeTextureEnvironment.current()
                    .parameter(unit, GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB, savedNativeSource0Rgb);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void scaleValuesOtherThanOneTwoFourRefuseAsInvalidValue() {
        int savedScale = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE);
        try {
            assertTrue(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, 2.0f));
            DirectGlExecutor.EXECUTOR.getError();
            long generation = GLStateManager.ctx().fragmentGeneration;

            assertFalse(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, 3));
            assertError(GL11.GL_INVALID_VALUE, "RGB scale 3, scalar int", false);
            assertFalse(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, GL11.GL_ALPHA_SCALE, 1.5f));
            assertError(GL11.GL_INVALID_VALUE, "alpha scale 1.5, scalar float", false);
            assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE,
                    FloatBuffer.wrap(new float[] {0.5f})));
            assertError(GL11.GL_INVALID_VALUE, "RGB scale 0.5, float buffer", false);
            assertFalse(GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_ALPHA_SCALE,
                    IntBuffer.wrap(new int[] {0})));
            assertError(GL11.GL_INVALID_VALUE, "alpha scale 0, int buffer", false);
            assertEquals(2, GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE),
                    "a refused scale must not move the tracked scale");
            assertEquals(generation, GLStateManager.ctx().fragmentGeneration,
                    "a refused scale must not bump the fragment generation");

            for (float scale : new float[] {1.0f, 2.0f, 4.0f}) {
                assertTrue(GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, scale));
            }
            assertError(GL11.GL_NO_ERROR, "scales 1/2/4 stay valid", false);
            // LOD bias keeps any finite value, buffer form included.
            assertTrue(GLSMTexEnvGen.glTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                    GL14.GL_TEXTURE_LOD_BIAS, FloatBuffer.wrap(new float[] {-0.75f})));
            assertError(GL11.GL_NO_ERROR, "finite LOD bias stays valid", false);
            assertFalse(GLSMTexEnvGen.glTexEnv(GL14.GL_TEXTURE_FILTER_CONTROL,
                    GL14.GL_TEXTURE_LOD_BIAS, FloatBuffer.wrap(new float[] {Float.NaN})));
            assertError(GL11.GL_INVALID_VALUE, "non-finite LOD bias, float buffer", false);
        } finally {
            if (savedScale == 1 || savedScale == 2 || savedScale == 4) {
                GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, savedScale);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void compiledUndefinedValueErrorsOnReplayNotAtCompileTime() {
        int savedMode = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
        try {
            assertTrue(GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV,
                    GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE));
            DirectGlExecutor.EXECUTOR.getError();

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, BAD);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
            DisplayListManager.glEndList();
            assertError(GL11.GL_NO_ERROR, "compiling an undefined value records no error", false);
            assertEquals(GL11.GL_MODULATE, GLSMTexEnvGen.glGetTexEnvi(
                    GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                    "a COMPILE-only call does not execute yet");

            DisplayListManager.glCallList(LIST_ID);
            assertError(GL11.GL_INVALID_ENUM, "replaying the undefined value records its error", false);
            assertEquals(GL13.GL_COMBINE, GLSMTexEnvGen.glGetTexEnvi(
                    GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                    "the compiled valid call still applies on replay");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, BAD);
            assertError(GL11.GL_INVALID_ENUM,
                    "compile-and-execute records the refusal error at once", false);
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertError(GL11.GL_INVALID_ENUM, "replay records the refusal error again", false);
            assertEquals(GL13.GL_COMBINE, GLSMTexEnvGen.glGetTexEnvi(
                    GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                    "the refused value never moves the mode");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTexEnvGen.glTexEnvf(GL11.GL_TEXTURE_ENV,
                    GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE + 0.5f);
            DisplayListManager.glEndList();
            assertError(GL11.GL_NO_ERROR,
                    "compiling a fractional env mode records no error", false);
            DisplayListManager.glCallList(LIST_ID);
            assertError(GL11.GL_INVALID_ENUM,
                    "replaying a fractional env mode records its error", false);
            assertEquals(GL13.GL_COMBINE, GLSMTexEnvGen.glGetTexEnvi(
                    GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE),
                    "the refused fractional value never moves the mode");
        } finally {
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
