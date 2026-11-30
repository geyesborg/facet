package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The matrix helper's contract: the normal matrix is the transpose of the model
 * view inverse's upper 3x3 (the GL definition the uniform packer's stage supply
 * uses), in the column-major nine-float form the Lane 2 window patch writes.
 */
class PackMatrixMathTest {

    @Test
    void normalMatrixOfIdentityIsIdentity() {
        float[] identity = new float[16];
        PackMatrixMath.identity(identity);
        float[] out = new float[9];
        PackMatrixMath.normalMatrix(identity, out);
        assertArrayEquals(new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, out, 0.0f);
    }

    @Test
    void normalMatrixTransposesTheInverseUpper3x3() {
        // A non-uniform scale: the model view diag(2, 4, 8) has inverse
        // diag(1/2, 1/4, 1/8), whose transpose is itself - so this case alone
        // cannot distinguish transpose from copy; the rotation below can.
        float[] scaleInverse = new float[16];
        PackMatrixMath.identity(scaleInverse);
        scaleInverse[0] = 0.5f;
        scaleInverse[5] = 0.25f;
        scaleInverse[10] = 0.125f;
        float[] out = new float[9];
        PackMatrixMath.normalMatrix(scaleInverse, out);
        assertArrayEquals(new float[]{
                0.5f, 0, 0,
                0, 0.25f, 0,
                0, 0, 0.125f}, out, 0.0f);

        // A rotation about Z by 90 degrees: R = [0 -1 0; 1 0 0; 0 0 1] in
        // row form, stored column-major as columns (0,1,0), (-1,0,0), (0,0,1).
        // Its inverse is its transpose, and the normal matrix of R is
        // transpose(inverse(R)) = R itself.
        float[] rotation = {0, 1, 0, 0, -1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        float[] inverse = new float[16];
        assertTrue(PackMatrixMath.invert(rotation, inverse));
        PackMatrixMath.normalMatrix(inverse, out);
        assertArrayEquals(new float[]{
                0, 1, 0,
                -1, 0, 0,
                0, 0, 1}, out, 1.0e-6f);
    }

    @Test
    void normalMatrixUndoesNonUniformScaleForNormals() {
        // For a pure scale model view diag(2, 4, 8), the normal matrix must be
        // diag(1/2, 1/4, 1/8): normals scale by the inverse, the property that
        // makes the transpose-of-inverse the right definition.
        float[] modelView = new float[16];
        PackMatrixMath.identity(modelView);
        modelView[0] = 2.0f;
        modelView[5] = 4.0f;
        modelView[10] = 8.0f;
        float[] inverse = new float[16];
        assertTrue(PackMatrixMath.invert(modelView, inverse));
        float[] out = new float[9];
        PackMatrixMath.normalMatrix(inverse, out);
        assertArrayEquals(new float[]{
                0.5f, 0, 0,
                0, 0.25f, 0,
                0, 0, 0.125f}, out, 1.0e-6f);
    }
}
