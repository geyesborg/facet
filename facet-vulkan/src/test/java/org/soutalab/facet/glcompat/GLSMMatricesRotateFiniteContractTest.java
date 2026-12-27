package org.soutalab.facet.glcompat;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GLSM tracked-stack rotate entries refused a zero axis but let a non-finite
 * angle/axis through: NaN comparisons made the zero check pass, normalize wrote
 * NaN, and the stack top (plus any recorded relative transform) was poisoned for
 * every later draw until pop/loadIdentity. A finite axis large enough to overflow
 * its squared length normalized to a zero axis and corrupted the top the same way.
 */
class GLSMMatricesRotateFiniteContractTest {
    private static final float EPS = 1.0e-5f;

    @BeforeEach
    void resetTrackedStack() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
    }

    @AfterEach
    void restoreTrackedStack() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
    }

    private static void assertIdentity(String what) {
        float[] values = new float[16];
        GLStateManager.getModelViewMatrix().get(values);
        float[] identity = new float[16];
        new Matrix4f().get(identity);
        for (int i = 0; i < 16; i++) {
            assertEquals(identity[i], values[i], EPS, what + " element " + i);
        }
    }

    @Test
    void nonFiniteFloatRotateIsRefused() {
        int generation = GLSMMatrices.getMvGeneration();
        GLSMMatrices.glRotatef(Float.NaN, 0.0f, 1.0f, 0.0f);
        GLSMMatrices.glRotatef(90.0f, Float.NaN, 0.0f, 0.0f);
        GLSMMatrices.glRotatef(Float.POSITIVE_INFINITY, 0.0f, 1.0f, 0.0f);
        GLSMMatrices.glRotatef(90.0f, 0.0f, Float.NEGATIVE_INFINITY, 0.0f);
        // Finite axis, squared length overflows: normalize would yield a zero axis.
        GLSMMatrices.glRotatef(90.0f, 1.0e20f, 0.0f, 0.0f);
        // Double-angle overload delegates through a float cast that can overflow.
        GLSMMatrices.glRotatef(1.0e308, 0.0f, 1.0f, 0.0f);
        assertIdentity("non-finite glRotatef leaves the stack top alone");
        assertEquals(generation, GLSMMatrices.getMvGeneration(),
                "a refused rotate does not bump the matrix generation");
    }

    @Test
    void nonFiniteDoubleRotateIsRefused() {
        int generation = GLSMMatrices.getMvGeneration();
        GLSMMatrices.glRotated(Double.NaN, 0.0, 1.0, 0.0);
        GLSMMatrices.glRotated(90.0, 0.0, Double.POSITIVE_INFINITY, 0.0);
        // Finite doubles that cast to float infinity / a zero axis.
        GLSMMatrices.glRotated(1.0e308, 0.0, 1.0, 0.0);
        GLSMMatrices.glRotated(90.0, 1.0e308, 0.0, 0.0);
        // 1.0e-160: double lenSq (1.0e-320) is nonzero, so only the float-cast
        // zero-axis guard refuses it; a smaller axis would underflow baseline too.
        GLSMMatrices.glRotated(90.0, 1.0e-160, 0.0, 0.0);
        assertIdentity("non-finite glRotated leaves the stack top alone");
        assertEquals(generation, GLSMMatrices.getMvGeneration(),
                "a refused rotate does not bump the matrix generation");
    }

    @Test
    void nonFiniteQuaternionRotateIsRefused() {
        int generation = GLSMMatrices.getMvGeneration();
        GLSMMatrices.glRotatef(new Quaternionf(Float.NaN, 0.0f, 0.0f, 1.0f));
        GLSMMatrices.glRotatef(new Quaternionf(0.0f, 0.0f, 0.0f, Float.POSITIVE_INFINITY));
        assertIdentity("non-finite quaternion rotate leaves the stack top alone");
        assertEquals(generation, GLSMMatrices.getMvGeneration(),
                "a refused rotate does not bump the matrix generation");
    }

    @Test
    void finiteQuaternionOverflowingTheMatrixIsRefused() {
        int generation = GLSMMatrices.getMvGeneration();
        // Finite components, but products overflow: entries become Infinity and
        // Infinity - Infinity (NaN) before glMultMatrix, which does not validate.
        GLSMMatrices.glRotatef(new Quaternionf(1.0e20f, 1.0e20f, 1.0e20f, 1.0e20f));
        // A single huge component overflows the diagonal entries alone.
        GLSMMatrices.glRotatef(new Quaternionf(1.0e20f, 0.0f, 0.0f, 0.0f));
        assertIdentity("overflowing quaternion rotate leaves the stack top alone");
        assertEquals(generation, GLSMMatrices.getMvGeneration(),
                "a refused rotate does not bump the matrix generation");
    }

    @Test
    void finiteRotateStillLands() {
        int generation = GLSMMatrices.getMvGeneration();
        GLSMMatrices.glRotatef(90.0f, 0.0f, 1.0f, 0.0f);
        float[] values = new float[16];
        GLStateManager.getModelViewMatrix().get(values);
        float[] expected = new float[16];
        new Matrix4f().rotate((float) Math.toRadians(90.0), 0.0f, 1.0f, 0.0f).get(expected);
        for (int i = 0; i < 16; i++) {
            assertEquals(expected[i], values[i], EPS, "finite rotate element " + i);
        }
        assertTrue(GLSMMatrices.getMvGeneration() > generation,
                "a finite rotate still bumps the matrix generation");
    }
}
