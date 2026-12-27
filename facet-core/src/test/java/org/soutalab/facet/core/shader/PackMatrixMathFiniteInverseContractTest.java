package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link PackMatrixMath#invert} promises a degenerate matrix degrades to the
 * identity instead of NaNs in the uniform block. The affine fast path's
 * determinant check never sees the translation column, so a non-finite (or
 * overflowing) inverse translation must take the same false/identity exit.
 */
class PackMatrixMathFiniteInverseContractTest {

    private static final float[] IDENTITY = {
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1};

    @Test
    void nanAffineTranslationDegradesToIdentity() {
        float[] m = IDENTITY.clone();
        m[12] = Float.NaN;
        float[] out = new float[16];
        assertFalse(PackMatrixMath.invert(m, out));
        assertArrayEquals(IDENTITY, out, 0.0f);
        float[] workspaceOut = new float[16];
        assertFalse(PackMatrixMath.invert(m, workspaceOut, new float[16]));
        assertArrayEquals(IDENTITY, workspaceOut, 0.0f);
    }

    @Test
    void infiniteAffineTranslationDegradesToIdentity() {
        float[] m = IDENTITY.clone();
        m[13] = Float.POSITIVE_INFINITY;
        float[] out = new float[16];
        assertFalse(PackMatrixMath.invert(m, out));
        assertArrayEquals(IDENTITY, out, 0.0f);
    }

    @Test
    void overflowingAffineInverseTranslationDegradesToIdentity() {
        // diag(1e-30, 1, 1) with tx=1e30: the inverse scale 1e30 is finite,
        // but the inverse translation -(1e30 * 1e30) overflows to -Infinity.
        float[] m = {
                1.0e-30f, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                1.0e30f, 0, 0, 1};
        float[] out = new float[16];
        assertFalse(PackMatrixMath.invert(m, out));
        assertArrayEquals(IDENTITY, out, 0.0f);
    }

    @Test
    void overflowingGeneralInverseDegradesToIdentity() {
        // Non-affine (m[15]=2): diag(1e-30, 1, 1, 2) with tx=1e30 scales an
        // adjugate entry past Float.MAX_VALUE in the general path.
        float[] m = {
                1.0e-30f, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                1.0e30f, 0, 0, 2};
        float[] out = new float[16];
        assertFalse(PackMatrixMath.invert(m, out));
        assertArrayEquals(IDENTITY, out, 0.0f);
    }

    @Test
    void ordinaryAffineInverseIsUnchanged() {
        // Rotation about Z by 90 degrees with translation (1, 2, 3): the
        // inverse is the transposed rotation with translation (-2, 1, -3) in
        // column-major storage, exactly as before the finite check.
        float[] m = {0, 1, 0, 0, -1, 0, 0, 0, 0, 0, 1, 0, 1, 2, 3, 1};
        float[] out = new float[16];
        assertTrue(PackMatrixMath.invert(m, out));
        assertArrayEquals(new float[]{
                0, -1, 0, 0,
                1, 0, 0, 0,
                0, 0, 1, 0,
                -2, 1, -3, 1}, out, 0.0f);
    }
}
