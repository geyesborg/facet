package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The buffer forms of glTexEnv/glTexGen and their getters must refuse a
 * short buffer or a non-finite component instead of throwing
 * IndexOutOfBoundsException out of a GL call (after a partial write, for
 * the getters) or recording a NaN/infinite env colour or texgen plane
 * into the tracked state and its mirror. A refused call leaves the
 * recorded state and the texgen generation unchanged.
 */
class TexEnvGenBufferRefusalContractTest {

    private final float[] snapshotColour = new float[4];
    private final float[] snapshotPlane = new float[4];
    private int snapshotMode;

    @BeforeEach
    void snapshot() {
        FloatBuffer colour = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, colour);
        colour.get(snapshotColour);
        FloatBuffer plane = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE, plane);
        plane.get(snapshotPlane);
        snapshotMode = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
    }

    @AfterEach
    void restore() {
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                FloatBuffer.wrap(snapshotColour));
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, snapshotMode);
        // Refused calls now record their GL error; drain it so it cannot leak.
        DirectGlExecutor.EXECUTOR.getError();
    }

    private float[] envColour() {
        FloatBuffer colour = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, colour);
        float[] out = new float[4];
        colour.get(out);
        return out;
    }

    private float[] objectPlaneS() {
        FloatBuffer plane = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE, plane);
        float[] out = new float[4];
        plane.get(out);
        return out;
    }

    @Test
    void nonFiniteEnvColourIsRefused() {
        float[] good = {0.25f, 0.5f, 0.75f, 1.0f};
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, FloatBuffer.wrap(good));
        assertArrayEquals(good, envColour());

        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                FloatBuffer.wrap(new float[]{Float.NaN, 0.0f, 0.0f, 1.0f}));
        assertArrayEquals(good, envColour(), "a NaN env colour must not be recorded");
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                FloatBuffer.wrap(new float[]{0.0f, Float.POSITIVE_INFINITY, 0.0f, 1.0f}));
        assertArrayEquals(good, envColour(), "an infinite env colour must not be recorded");
    }

    @Test
    void emptyIntBufferTexEnvIsRefusedNotThrown() {
        GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV,
                GL11.GL_TEXTURE_ENV_MODE, IntBuffer.allocate(0)));
        assertEquals(GL11.GL_MODULATE,
                GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));
    }

    @Test
    void shortGetterBuffersAreNotPartiallyWritten() {
        FloatBuffer floats = FloatBuffer.wrap(new float[]{9.0f, 9.0f});
        assertDoesNotThrow(() -> GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV,
                GL11.GL_TEXTURE_ENV_COLOR, floats));
        assertEquals(9.0f, floats.get(0));
        assertEquals(9.0f, floats.get(1));

        IntBuffer ints = IntBuffer.wrap(new int[]{7, 7});
        assertDoesNotThrow(() -> GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV,
                GL11.GL_TEXTURE_ENV_COLOR, ints));
        assertEquals(7, ints.get(0));
        assertEquals(7, ints.get(1));

        FloatBuffer plane = FloatBuffer.wrap(new float[]{9.0f, 9.0f, 9.0f});
        assertDoesNotThrow(() -> GLSMTexEnvGen.glGetTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE, plane));
        assertEquals(9.0f, plane.get(0));
        assertEquals(9.0f, plane.get(2));

        assertDoesNotThrow(() -> GLSMTexEnvGen.glGetTexGen(GL11.GL_S,
                GL11.GL_TEXTURE_GEN_MODE, IntBuffer.allocate(0)));
        assertDoesNotThrow(() -> GLSMTexEnvGen.glGetTexEnv(GL11.GL_TEXTURE_ENV,
                GL11.GL_TEXTURE_ENV_MODE, FloatBuffer.allocate(0)));
    }

    @Test
    void shortOrNonFiniteTexGenPlanesAreRefused() {
        float[] before = objectPlaneS();
        int generation = GLStateManager.getTexGenGeneration();

        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE,
                FloatBuffer.wrap(new float[]{1.0f, 2.0f})));
        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_OBJECT_PLANE,
                FloatBuffer.wrap(new float[]{Float.NaN, 0.0f, 0.0f, 0.0f})));
        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_EYE_PLANE,
                DoubleBuffer.wrap(new double[]{0.0, Double.POSITIVE_INFINITY, 0.0, 0.0})));
        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_TEXTURE_GEN_MODE,
                GL11.GL_OBJECT_PLANE, FloatBuffer.wrap(new float[]{5.0f, 5.0f, 5.0f, 5.0f})));
        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE,
                DoubleBuffer.allocate(0)));
        assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE,
                IntBuffer.allocate(0)));

        assertArrayEquals(before, objectPlaneS(), "a refused plane must not move the S plane");
        assertEquals(generation, GLStateManager.getTexGenGeneration(),
                "a refused texgen call must not bump the texgen generation");
    }

    @Test
    void shortDoubleBufferModeIsAcceptedNotThrown() {
        // GL_TEXTURE_GEN_MODE reads one component, so a valid one-, two- or
        // three-element DoubleBuffer must set the mode, not throw reading
        // plane components the mode form never needed.
        int restoreMode = GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE);
        int[] modes = {GL11.GL_OBJECT_LINEAR, GL11.GL_EYE_LINEAR, GL11.GL_SPHERE_MAP};
        for (int count = 1; count <= 3; count++) {
            double[] values = new double[count];
            values[0] = modes[count - 1];
            int wanted = modes[count - 1];
            assertDoesNotThrow(() -> GLSMTexEnvGen.glTexGen(GL11.GL_S,
                    GL11.GL_TEXTURE_GEN_MODE, DoubleBuffer.wrap(values)),
                    count + "-element mode buffer");
            assertEquals(wanted, GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE),
                    count + "-element mode buffer must record the mode");
        }
        // restoreMode 0 is the seat's unset default, not a restorable
        // mode: reset both seats to GL_EYE_LINEAR rather than leak the
        // last mode this test set.
        int resetMode = restoreMode != 0 ? restoreMode : GL11.GL_EYE_LINEAR;
        GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, resetMode);
        org.soutalab.facet.vulkan.NativeTexGen.current()
                .setMode(org.soutalab.facet.vulkan.NativeTexGen.S, resetMode);
    }
}
