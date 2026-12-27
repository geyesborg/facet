package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The agreement of the integer and float texture-environment APIs (rewrite-regression audit
 * 0.3-era item BH-34).
 *
 * <p>GL has four scalar spellings of the same state - {@code glTexEnvi}/{@code glTexEnvf} and
 * their buffer forms, read back by {@code glGetTexEnvi}/{@code glGetTexEnvf} and theirs - and a
 * mod may use any of them. The pre-rewrite implementation kept the two families in separate
 * code, and they disagreed: a combine mode set through the float entry was invisible to the
 * integer query. Both setters now funnel into the one {@code handleTexEnvScalar} and the one
 * per-unit {@code TexEnvState}, and the float query is the integer query's value. These tests
 * pin that agreement behaviourally for every scalar parameter the state tracks: set through
 * one spelling, the value must read back identically through all of them, including the
 * {@code GL_TEXTURE_ENV_COLOR} conversion (floats in, {@code c * 2147483647} integers out)
 * that the buffer forms specify.
 *
 * <p>The state under test is the shared primary context's active unit, so the unit's whole
 * texture-environment state is snapshotted before each test and restored afterwards.
 */
class TexEnvIntFloatAgreementContractTest {

    private static final int ENV = GL11.GL_TEXTURE_ENV;

    /** Every scalar pname {@code handleTexEnvScalar} tracks, with two distinct legal values each. */
    private static final int[][] ENUM_PNAMES = {
            {GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE, GL11.GL_REPLACE},
            {GL13.GL_COMBINE_RGB, GL11.GL_MODULATE, GL13.GL_INTERPOLATE},
            {GL13.GL_COMBINE_ALPHA, GL11.GL_REPLACE, GL11.GL_ADD},
            {GL13.GL_SOURCE0_RGB, GL11.GL_TEXTURE, GL13.GL_PREVIOUS},
            {GL13.GL_SOURCE1_RGB, GL13.GL_CONSTANT, GL13.GL_PRIMARY_COLOR},
            {GL13.GL_SOURCE2_RGB, GL13.GL_PREVIOUS, GL11.GL_TEXTURE},
            {GL13.GL_SOURCE0_ALPHA, GL11.GL_TEXTURE, GL13.GL_CONSTANT},
            {GL13.GL_SOURCE1_ALPHA, GL13.GL_PREVIOUS, GL11.GL_TEXTURE},
            {GL13.GL_SOURCE2_ALPHA, GL13.GL_CONSTANT, GL13.GL_PREVIOUS},
            {GL13.GL_OPERAND0_RGB, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR},
            {GL13.GL_OPERAND1_RGB, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA},
            {GL13.GL_OPERAND2_RGB, GL11.GL_ONE_MINUS_SRC_COLOR, GL11.GL_SRC_COLOR},
            {GL13.GL_OPERAND0_ALPHA, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA},
            {GL13.GL_OPERAND1_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_SRC_ALPHA},
            {GL13.GL_OPERAND2_ALPHA, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA},
    };

    private static final int[] SCALE_PNAMES = {GL13.GL_RGB_SCALE, GL11.GL_ALPHA_SCALE};

    private final int[] snapshotEnums = new int[ENUM_PNAMES.length];
    private final int[] snapshotScales = new int[SCALE_PNAMES.length];
    private final float[] snapshotColour = new float[4];

    @BeforeEach
    void snapshot() {
        for (int i = 0; i < ENUM_PNAMES.length; i++) {
            snapshotEnums[i] = GLSMTexEnvGen.glGetTexEnvi(ENV, ENUM_PNAMES[i][0]);
        }
        for (int i = 0; i < SCALE_PNAMES.length; i++) {
            snapshotScales[i] = GLSMTexEnvGen.glGetTexEnvi(ENV, SCALE_PNAMES[i]);
        }
        FloatBuffer colour = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, colour);
        for (int i = 0; i < 4; i++) snapshotColour[i] = colour.get(i);
    }

    @AfterEach
    void restore() {
        for (int i = 0; i < ENUM_PNAMES.length; i++) {
            GLSMTexEnvGen.glTexEnvi(ENV, ENUM_PNAMES[i][0], snapshotEnums[i]);
        }
        for (int i = 0; i < SCALE_PNAMES.length; i++) {
            GLSMTexEnvGen.glTexEnvi(ENV, SCALE_PNAMES[i], snapshotScales[i]);
        }
        GLSMTexEnvGen.glTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, FloatBuffer.wrap(snapshotColour));
    }

    @Test
    void enumParametersAgreeAcrossEverySpelling() {
        for (int[] row : ENUM_PNAMES) {
            int pname = row[0];
            int first = row[1];
            int second = row[2];

            GLSMTexEnvGen.glTexEnvi(ENV, pname, first);
            assertEquals(first, GLSMTexEnvGen.glGetTexEnvi(ENV, pname),
                    "int set, int query, pname 0x" + Integer.toHexString(pname));
            assertEquals((float) first, GLSMTexEnvGen.glGetTexEnvf(ENV, pname),
                    "int set, float query, pname 0x" + Integer.toHexString(pname));

            GLSMTexEnvGen.glTexEnvf(ENV, pname, (float) second);
            assertEquals(second, GLSMTexEnvGen.glGetTexEnvi(ENV, pname),
                    "float set, int query, pname 0x" + Integer.toHexString(pname));
            assertEquals((float) second, GLSMTexEnvGen.glGetTexEnvf(ENV, pname),
                    "float set, float query, pname 0x" + Integer.toHexString(pname));

            GLSMTexEnvGen.glTexEnv(ENV, pname, IntBuffer.wrap(new int[]{first}));
            assertEquals(first, GLSMTexEnvGen.glGetTexEnvi(ENV, pname),
                    "int-buffer set, int query, pname 0x" + Integer.toHexString(pname));

            IntBuffer ints = IntBuffer.allocate(1);
            GLSMTexEnvGen.glGetTexEnv(ENV, pname, ints);
            assertEquals(first, ints.get(0), "int-buffer query, pname 0x" + Integer.toHexString(pname));
            FloatBuffer floats = FloatBuffer.allocate(1);
            GLSMTexEnvGen.glGetTexEnv(ENV, pname, floats);
            assertEquals((float) first, floats.get(0),
                    "float-buffer query, pname 0x" + Integer.toHexString(pname));
        }
    }

    @Test
    void scaleParametersKeepTheirFloatValueAcrossSpellings() {
        for (int pname : SCALE_PNAMES) {
            GLSMTexEnvGen.glTexEnvf(ENV, pname, 2.0f);
            assertEquals(2.0f, GLSMTexEnvGen.glGetTexEnvf(ENV, pname),
                    "float set, float query, pname 0x" + Integer.toHexString(pname));
            assertEquals(2, GLSMTexEnvGen.glGetTexEnvi(ENV, pname),
                    "float set, int query, pname 0x" + Integer.toHexString(pname));
            GLSMTexEnvGen.glTexEnvi(ENV, pname, 4);
            assertEquals(4.0f, GLSMTexEnvGen.glGetTexEnvf(ENV, pname),
                    "int set, float query, pname 0x" + Integer.toHexString(pname));
            assertEquals(4, GLSMTexEnvGen.glGetTexEnvi(ENV, pname),
                    "int set, int query, pname 0x" + Integer.toHexString(pname));
        }
    }

    @Test
    void envColourConvertsBetweenTheBufferForms() {
        float[] colour = {0.25f, 0.5f, 0.75f, 1.0f};
        GLSMTexEnvGen.glTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, FloatBuffer.wrap(colour));

        FloatBuffer floats = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, floats);
        for (int i = 0; i < 4; i++) {
            assertEquals(colour[i], floats.get(i), "the float form reads the colour back unchanged");
        }
        IntBuffer ints = IntBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, ints);
        for (int i = 0; i < 4; i++) {
            assertEquals((int) (colour[i] * 2147483647.0f), ints.get(i),
                    "the integer form reads the colour scaled by 2^31 - 1, as GL specifies");
        }
    }

    @Test
    void queriesForAnotherTargetReadZero() {
        assertEquals(0, GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_ENV_MODE),
                "tex-env state exists only for GL_TEXTURE_ENV; other targets read 0");
        // The refused query records GL_INVALID_ENUM; drain it so it cannot leak.
        DirectGlExecutor.EXECUTOR.getError();
    }
}
