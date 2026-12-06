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
        return invert(m, out, new float[16]);
    }

    /**
     * {@link #invert(float[], float[])} with the caller's workspace: {@code scratch}
     * is a {@code float[16]} the adjugate is staged in, so a caller on a per-draw
     * path pays no allocation for it. The arithmetic is the two-argument form's,
     * operation for operation - only the workspace's source differs - and
     * {@code scratch} may alias neither {@code m} nor {@code out}.
     */
    public static boolean invert(float[] m, float[] out, float[] scratch) {
        float[] inv = scratch;
        inv[0] = m[5] * (m[10] * m[15] - m[11] * m[14])
                - m[9] * (m[6] * m[15] - m[7] * m[14])
                + m[13] * (m[6] * m[11] - m[7] * m[10]);
        inv[4] = -m[4] * (m[10] * m[15] - m[11] * m[14])
                + m[8] * (m[6] * m[15] - m[7] * m[14])
                - m[12] * (m[6] * m[11] - m[7] * m[10]);
        inv[8] = m[4] * (m[9] * m[15] - m[11] * m[13])
                - m[8] * (m[5] * m[15] - m[7] * m[13])
                + m[12] * (m[5] * m[11] - m[7] * m[9]);
        inv[12] = -m[4] * (m[9] * m[14] - m[10] * m[13])
                + m[8] * (m[5] * m[14] - m[6] * m[13])
                - m[12] * (m[5] * m[10] - m[6] * m[9]);
        inv[1] = -m[1] * (m[10] * m[15] - m[11] * m[14])
                + m[9] * (m[2] * m[15] - m[3] * m[14])
                - m[13] * (m[2] * m[11] - m[3] * m[10]);
        inv[5] = m[0] * (m[10] * m[15] - m[11] * m[14])
                - m[8] * (m[2] * m[15] - m[3] * m[14])
                + m[12] * (m[2] * m[11] - m[3] * m[10]);
        inv[9] = -m[0] * (m[9] * m[15] - m[11] * m[13])
                + m[8] * (m[1] * m[15] - m[3] * m[13])
                - m[12] * (m[1] * m[11] - m[3] * m[9]);
        inv[13] = m[0] * (m[9] * m[14] - m[10] * m[13])
                - m[8] * (m[1] * m[14] - m[2] * m[13])
                + m[12] * (m[1] * m[10] - m[2] * m[9]);
        inv[2] = m[1] * (m[6] * m[15] - m[7] * m[14])
                - m[5] * (m[2] * m[15] - m[3] * m[14])
                + m[13] * (m[2] * m[7] - m[3] * m[6]);
        inv[6] = -m[0] * (m[6] * m[15] - m[7] * m[14])
                + m[4] * (m[2] * m[15] - m[3] * m[14])
                - m[12] * (m[2] * m[7] - m[3] * m[6]);
        inv[10] = m[0] * (m[5] * m[15] - m[7] * m[13])
                - m[4] * (m[1] * m[15] - m[3] * m[13])
                + m[12] * (m[1] * m[7] - m[3] * m[5]);
        inv[14] = -m[0] * (m[5] * m[14] - m[6] * m[13])
                + m[4] * (m[1] * m[14] - m[2] * m[13])
                - m[12] * (m[1] * m[6] - m[2] * m[5]);
        inv[3] = -m[1] * (m[6] * m[11] - m[7] * m[10])
                + m[5] * (m[2] * m[11] - m[3] * m[10])
                - m[9] * (m[2] * m[7] - m[3] * m[6]);
        inv[7] = m[0] * (m[6] * m[11] - m[7] * m[10])
                - m[4] * (m[2] * m[11] - m[3] * m[10])
                + m[8] * (m[2] * m[7] - m[3] * m[6]);
        inv[11] = -m[0] * (m[5] * m[11] - m[7] * m[9])
                + m[4] * (m[1] * m[11] - m[3] * m[9])
                - m[8] * (m[1] * m[7] - m[3] * m[5]);
        inv[15] = m[0] * (m[5] * m[10] - m[6] * m[9])
                - m[4] * (m[1] * m[10] - m[2] * m[9])
                + m[8] * (m[1] * m[6] - m[2] * m[5]);
        float det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12];
        float invDet = det == 0.0f ? Float.NaN : 1.0f / det;
        if (!Float.isFinite(det) || !Float.isFinite(invDet)) {
            identity(out);
            return false;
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
        for (int i = 0; i < 16; i++) {
            out[i] = (i % 5 == 0) ? 1.0f : 0.0f;
        }
    }

    private PackMatrixMath() {
    }
}
