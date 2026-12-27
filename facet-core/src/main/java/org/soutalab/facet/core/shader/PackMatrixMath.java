/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

/**
 * Column-major 4x4 matrix arithmetic on flat {@code float[16]} arrays, in the storage
 * order GL hands the renderer its matrices ({@code glGetFloatv} / the state mirror's
 * arrays) and the pack uniform packer writes them. Used by the Lane 2 window emission to
 * compose per-draw model views: a captured draw's model view is the camera view times
 * the draw's own transform, so the transform a shadow-window draw needs is recovered as
 * {@code inverse(mainView) * captured} and re-based onto the shadow view.
 */
public final class PackMatrixMath {

    /** {@code out = a * b} (column-major). {@code out} may alias neither input. */
    public static void multiply(float[] a, float[] b, float[] out) {
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0.0f;
                for (int k = 0; k < 4; k++) {
                    sum += a[k * 4 + row] * b[col * 4 + k];
                }
                out[col * 4 + row] = sum;
            }
        }
    }

    /**
     * Inverts {@code m} into {@code out} (the classical adjugate form, as in
     * gluInvertMatrix); returns false (and writes the identity) when the matrix is
     * singular, so a degenerate captured transform degrades to an untransformed draw
     * instead of NaNs in the uniform block.
     */
    public static boolean invert(float[] m, float[] out) {
        if (m[3] == 0.0f && m[7] == 0.0f && m[11] == 0.0f && m[15] == 1.0f) {
            return invertAffine(m, out);
        }
        return invert(m, out, new float[16]);
    }

    /**
     * Fast path for column-major affine 4x4 matrices (bottom row {@code [0, 0, 0, 1]},
     * which covers all standard GL/Minecraft modelView matrices). Inverts the upper-left 3x3
     * and computes {@code -inv3x3 * t} with zero allocation and safe aliasing.
     */
    private static boolean invertAffine(float[] m, float[] out) {
        float m0 = m[0], m1 = m[1], m2 = m[2];
        float m4 = m[4], m5 = m[5], m6 = m[6];
        float m8 = m[8], m9 = m[9], m10 = m[10];
        float m12 = m[12], m13 = m[13], m14 = m[14];

        float c0 = m5 * m10 - m9 * m6;
        float c4 = m8 * m6 - m4 * m10;
        float c8 = m4 * m9 - m8 * m5;
        float det = m0 * c0 + m1 * c4 + m2 * c8;
        float invDet = det == 0.0f ? Float.NaN : 1.0f / det;
        if (!Float.isFinite(det) || !Float.isFinite(invDet)) {
            identity(out);
            return false;
        }
        float c1 = m9 * m2 - m1 * m10;
        float c5 = m0 * m10 - m8 * m2;
        float c9 = m8 * m1 - m0 * m9;
        float c2 = m1 * m6 - m5 * m2;
        float c6 = m4 * m2 - m0 * m6;
        float c10 = m0 * m5 - m4 * m1;

        float o0 = c0 * invDet;
        float o1 = c1 * invDet;
        float o2 = c2 * invDet;
        float o4 = c4 * invDet;
        float o5 = c5 * invDet;
        float o6 = c6 * invDet;
        float o8 = c8 * invDet;
        float o9 = c9 * invDet;
        float o10 = c10 * invDet;
        float o12 = -(o0 * m12 + o4 * m13 + o8 * m14);
        float o13 = -(o1 * m12 + o5 * m13 + o9 * m14);
        float o14 = -(o2 * m12 + o6 * m13 + o10 * m14);
        // The determinant check above never sees the translation column, so a
        // NaN/Infinity translation (or an inverse translation that overflows)
        // would otherwise return true with non-finite values in out.
        if (!Float.isFinite(o0) || !Float.isFinite(o1) || !Float.isFinite(o2)
                || !Float.isFinite(o4) || !Float.isFinite(o5) || !Float.isFinite(o6)
                || !Float.isFinite(o8) || !Float.isFinite(o9) || !Float.isFinite(o10)
                || !Float.isFinite(o12) || !Float.isFinite(o13) || !Float.isFinite(o14)) {
            identity(out);
            return false;
        }

        out[0] = o0;
        out[1] = o1;
        out[2] = o2;
        out[3] = 0.0f;
        out[4] = o4;
        out[5] = o5;
        out[6] = o6;
        out[7] = 0.0f;
        out[8] = o8;
        out[9] = o9;
        out[10] = o10;
        out[11] = 0.0f;
        out[12] = o12;
        out[13] = o13;
        out[14] = o14;
        out[15] = 1.0f;
        return true;
    }

    /**
     * {@link #invert(float[], float[])} with the caller's workspace: {@code scratch}
     * is a {@code float[16]} the adjugate is staged in, so a caller on a per-draw
     * path pays no allocation for it. The arithmetic is the two-argument form's,
     * operation for operation - only the workspace's source differs - and
     * {@code scratch} may alias neither {@code m} nor {@code out}.
     */
    public static boolean invert(float[] m, float[] out, float[] scratch) {
        if (m[3] == 0.0f && m[7] == 0.0f && m[11] == 0.0f && m[15] == 1.0f) {
            return invertAffine(m, out);
        }
        float[] inv = scratch;
        float k0 = m[10] * m[15] - m[11] * m[14];
        float k1 = m[6] * m[15] - m[7] * m[14];
        float k2 = m[6] * m[11] - m[7] * m[10];
        float k3 = m[9] * m[15] - m[11] * m[13];
        float k4 = m[5] * m[15] - m[7] * m[13];
        float k5 = m[5] * m[11] - m[7] * m[9];
        float k6 = m[9] * m[14] - m[10] * m[13];
        float k7 = m[5] * m[14] - m[6] * m[13];
        float k8 = m[5] * m[10] - m[6] * m[9];
        float k9 = m[2] * m[15] - m[3] * m[14];
        float k10 = m[2] * m[11] - m[3] * m[10];
        float k11 = m[1] * m[15] - m[3] * m[13];
        float k12 = m[1] * m[11] - m[3] * m[9];
        float k13 = m[1] * m[14] - m[2] * m[13];
        float k14 = m[1] * m[10] - m[2] * m[9];
        float k15 = m[2] * m[7] - m[3] * m[6];
        float k16 = m[1] * m[7] - m[3] * m[5];
        float k17 = m[1] * m[6] - m[2] * m[5];

        inv[0] = m[5] * k0 - m[9] * k1 + m[13] * k2;
        inv[4] = -m[4] * k0 + m[8] * k1 - m[12] * k2;
        inv[8] = m[4] * k3 - m[8] * k4 + m[12] * k5;
        inv[12] = -m[4] * k6 + m[8] * k7 - m[12] * k8;
        inv[1] = -m[1] * k0 + m[9] * k9 - m[13] * k10;
        inv[5] = m[0] * k0 - m[8] * k9 + m[12] * k10;
        inv[9] = -m[0] * k3 + m[8] * k11 - m[12] * k12;
        inv[13] = m[0] * k6 - m[8] * k13 + m[12] * k14;
        inv[2] = m[1] * k1 - m[5] * k9 + m[13] * k15;
        inv[6] = -m[0] * k1 + m[4] * k9 - m[12] * k15;
        inv[10] = m[0] * k4 - m[4] * k11 + m[12] * k16;
        inv[14] = -m[0] * k7 + m[4] * k13 - m[12] * k17;
        inv[3] = -m[1] * k2 + m[5] * k10 - m[9] * k15;
        inv[7] = m[0] * k2 - m[4] * k10 + m[8] * k15;
        inv[11] = -m[0] * k5 + m[4] * k12 - m[8] * k16;
        inv[15] = m[0] * k8 - m[4] * k14 + m[8] * k17;

        float det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12];
        float invDet = det == 0.0f ? Float.NaN : 1.0f / det;
        if (!Float.isFinite(det) || !Float.isFinite(invDet)) {
            identity(out);
            return false;
        }
        for (int i = 0; i < 16; i++) {
            if (!Float.isFinite(inv[i] * invDet)) {
                identity(out);
                return false;
            }
        }
        for (int i = 0; i < 16; i++) {
            out[i] = inv[i] * invDet;
        }
        return true;
    }

    /**
     * Writes the normal matrix of a model view into {@code out} as nine floats in
     * column-major order (column {@code c} at {@code out[c * 3 + row]}): the
     * transpose of the inverse's upper 3x3, the GL normal matrix definition the
     * uniform packer's own stage supply uses. {@code inverseModelView} is the
     * output of {@link #invert} on the model view, so column {@code c} of the
     * result is row {@code c} of the inverse's upper 3x3 read across.
     */
    public static void normalMatrix(float[] inverseModelView, float[] out) {
        for (int col = 0; col < 3; col++) {
            for (int row = 0; row < 3; row++) {
                out[col * 3 + row] = inverseModelView[row * 4 + col];
            }
        }
    }

    /** Writes the identity matrix into {@code out}. */
    public static void identity(float[] out) {
        out[0] = 1.0f;  out[1] = 0.0f;  out[2] = 0.0f;  out[3] = 0.0f;
        out[4] = 0.0f;  out[5] = 1.0f;  out[6] = 0.0f;  out[7] = 0.0f;
        out[8] = 0.0f;  out[9] = 0.0f;  out[10] = 1.0f; out[11] = 0.0f;
        out[12] = 0.0f; out[13] = 0.0f; out[14] = 0.0f; out[15] = 1.0f;
    }

    private PackMatrixMath() {
    }
}
