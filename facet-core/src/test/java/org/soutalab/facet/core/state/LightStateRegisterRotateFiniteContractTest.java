package org.soutalab.facet.core.state;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A non-finite rotate must not poison the matrix stack top: cos/sin of a NaN or
 * infinite angle (or normalising a non-finite axis) is NaN, and writing that
 * through would corrupt every later draw until a pop or loadIdentity. The
 * refused rotate is a no-op, the same answer the zero axis already gives;
 * finite rotations are unchanged.
 */
class LightStateRegisterRotateFiniteContractTest {

    private static float[] top(LightStateRegister register) {
        float[] out = new float[16];
        register.currentMatrix(out);
        return out;
    }

    @Test
    void nonFiniteAngleLeavesTheTopUnchanged() {
        try (LightStateRegister register = new LightStateRegister()) {
            register.rotateCurrentMatrix(30.0f, 0.0f, 1.0f, 0.0f);
            float[] before = top(register);
            register.rotateCurrentMatrix(Float.NaN, 0.0f, 1.0f, 0.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.rotateCurrentMatrix(Float.POSITIVE_INFINITY, 1.0f, 0.0f, 0.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.rotateCurrentMatrix(Float.NEGATIVE_INFINITY, 1.0f, 2.0f, 3.0f);
            assertArrayEquals(before, top(register), 0.0f);
        }
    }

    @Test
    void nonFiniteAxisLeavesTheTopUnchanged() {
        try (LightStateRegister register = new LightStateRegister()) {
            register.rotateCurrentMatrix(30.0f, 0.0f, 0.0f, 1.0f);
            float[] before = top(register);
            register.rotateCurrentMatrix(45.0f, Float.NaN, 0.0f, 0.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.rotateCurrentMatrix(45.0f, 0.0f, Float.POSITIVE_INFINITY, 0.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.rotateCurrentMatrix(45.0f, 0.0f, 0.0f, Float.NEGATIVE_INFINITY);
            assertArrayEquals(before, top(register), 0.0f);
        }
    }

    @Test
    void finiteAndZeroAxisRotationsAreUnchanged() {
        try (LightStateRegister register = new LightStateRegister()) {
            // Zero axis was already a no-op.
            float[] identity = top(register);
            register.rotateCurrentMatrix(45.0f, 0.0f, 0.0f, 0.0f);
            assertArrayEquals(identity, top(register), 0.0f);
            // A quarter turn about +Z maps +X onto +Y: column 0 becomes (0, 1, 0, 0).
            register.rotateCurrentMatrix(90.0f, 0.0f, 0.0f, 1.0f);
            float[] out = top(register);
            assertEquals(0.0f, out[0], 1.0e-6f);
            assertEquals(1.0f, out[1], 1.0e-6f);
            assertEquals(-1.0f, out[4], 1.0e-6f);
            assertEquals(0.0f, out[5], 1.0e-6f);
            assertEquals(1.0f, out[10], 0.0f);
            assertEquals(1.0f, out[15], 0.0f);
        }
    }
}
