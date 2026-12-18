package org.soutalab.facet.vulkan.terrain.lane1;

import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import java.util.Objects;

/** Builds the matching transform and cull planes for a camera-origin-relative view. */
public final class FrustumExtractor {

    public enum DepthConvention {
        VULKAN_ZERO_TO_ONE,
        OPENGL_NEG_ONE_TO_ONE
    }

    /** The origin subtracted from world coordinates, column-major transform, and immutable planes. */
    public record View(CameraPose origin, float[] viewProj, FrustumPlanes planes) {
        public View {
            viewProj = viewProj.clone();
        }

        @Override
        public float[] viewProj() {
            return viewProj.clone();
        }

        /**
         * Copies the view-projection into a caller-owned {@code float[16]} without
         * allocating. For per-frame consumers that read the values once and copy
         * them into their own state inside the call (Lane1TerrainFrontend's
         * prepareFrame path): the destination is never retained by the view, so
         * reusing one scratch across frames cannot alias retained state. The
         * public {@link #viewProj()} accessor keeps its defensive clone.
         */
        void copyViewProjInto(float[] dest) {
            Objects.requireNonNull(dest, "dest");
            if (dest.length != 16) {
                throw new IllegalArgumentException("a view matrix has exactly 16 coefficients");
            }
            System.arraycopy(viewProj, 0, dest, 0, 16);
        }
    }

    private FrustumExtractor() {
    }

    /** Per-thread matrix scratch for {@link #extract}: the product and the
     * determinant test are computed and consumed inside the call, so reused
     * instances yield identical values without the per-frame allocations. */
    private static final ThreadLocal<Matrix4f[]> MATRIX_SCRATCH =
            ThreadLocal.withInitial(() -> new Matrix4f[]{new Matrix4f(), new Matrix4f(), new Matrix4f()});
    private static final ThreadLocal<Matrix4d> DETERMINANT_SCRATCH =
            ThreadLocal.withInitial(Matrix4d::new);
    /** Per-thread array scratch for the JOML {@link #extract} form: the view-projection
     * dump and the plane coefficients are consumed inside the call (the {@link View}
     * constructor and {@link FrustumPlanes#of} both copy), so reused arrays yield
     * identical values without the per-frame allocations. */
    private static final ThreadLocal<float[][]> ARRAY_SCRATCH =
            ThreadLocal.withInitial(() -> new float[][]{new float[16], new float[FrustumPlanes.FLOAT_COUNT]});

    /**
     * Combines column-major projection and model-view matrices, each with 16 floats.
     * The model-view must operate on positions relative to {@code origin}. Retain its
     * eye-height, camera-mode and other local transforms. The depth convention describes
     * the supplied projection. Non-finite or singular transforms disable frustum culling
     * with permissive planes. The view-projection still contains the matrix product.
     */
    public static View extract(CameraPose origin, float[] projection, float[] modelView,
                               DepthConvention depthConvention) {
        return extract(origin, projection, modelView, depthConvention,
                new float[16], new float[FrustumPlanes.FLOAT_COUNT]);
    }

    /**
     * As {@link #extract(CameraPose, float[], float[], DepthConvention)}, with the two
     * intermediate arrays supplied by the caller (DS-PRODWAVE19-OUT candidate 8, caller side):
     * a per-frame caller reuses its own {@code viewProjScratch} (16 floats) and
     * {@code coefficientsScratch} ({@link FrustumPlanes#FLOAT_COUNT} floats) instead of paying
     * both allocations every frame. The arrays are read and written only inside this call -
     * the returned {@link View} and {@link FrustumPlanes} copy what they keep - so reuse
     * across frames cannot alias retained state.
     */
    public static View extract(CameraPose origin, float[] projection, float[] modelView,
                               DepthConvention depthConvention,
                               float[] viewProjScratch, float[] coefficientsScratch) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(depthConvention, "depthConvention");
        if (viewProjScratch.length != 16 || coefficientsScratch.length != FrustumPlanes.FLOAT_COUNT) {
            throw new IllegalArgumentException("scratch must be 16 / " + FrustumPlanes.FLOAT_COUNT + " floats");
        }
        Matrix4f[] scratch = MATRIX_SCRATCH.get();
        Matrix4f proj = matrix(projection, scratch[0]);
        Matrix4f view = matrix(modelView, scratch[1]);
        Matrix4f combined = proj.mul(view, scratch[2]);
        float[] viewProj = combined.get(viewProjScratch);
        FrustumPlanes planes = FrustumPlanes.permissive();
        Matrix4d determinantInput = DETERMINANT_SCRATCH.get();
        if (usable(proj, determinantInput) && usable(view, determinantInput)
                && usable(combined, determinantInput)) {
            float[] coefficients = coefficientsScratch;
            writePlane(viewProj, coefficients, FrustumPlanes.LEFT, 3, 0, 1);
            writePlane(viewProj, coefficients, FrustumPlanes.RIGHT, 3, 0, -1);
            writePlane(viewProj, coefficients, FrustumPlanes.BOTTOM, 3, 1, 1);
            writePlane(viewProj, coefficients, FrustumPlanes.TOP, 3, 1, -1);
            if (depthConvention == DepthConvention.VULKAN_ZERO_TO_ONE) {
                writePlane(viewProj, coefficients, FrustumPlanes.NEAR, 2, 2, 0);
            } else {
                writePlane(viewProj, coefficients, FrustumPlanes.NEAR, 3, 2, 1);
            }
            writePlane(viewProj, coefficients, FrustumPlanes.FAR, 3, 2, -1);
            planes = FrustumPlanes.of(coefficients);
        }
        return new View(origin, viewProj, planes);
    }

    /**
     * JOML form of {@link #extract(CameraPose, float[], float[], DepthConvention)} for
     * callers that already hold the two matrices as scratch: neither matrix is mutated
     * or retained, and the result is identical to converting both to column-major
     * {@code float[16]} arrays and calling the array form.
     */
    public static View extract(CameraPose origin, Matrix4fc projection, Matrix4fc modelView,
                               DepthConvention depthConvention) {
        float[][] arrays = ARRAY_SCRATCH.get();
        FrustumPlanes planes = extractPlanes(origin, projection, modelView, depthConvention, arrays[0]);
        return new View(origin, arrays[0], planes);
    }

    /**
     * The JOML extraction without the {@link View} wrapper: the combined
     * view-projection is written into the caller-owned {@code viewProjOut}
     * (exactly 16 floats) and only the planes are returned.
     * <p>
     * For per-frame callers that hand the transform straight to a consumer
     * which copies it inside the call (Lane1TerrainFrontend's prepareFrame
     * path): the returned {@link FrustumPlanes} is a fresh immutable value
     * the caller may retain, while {@code viewProjOut} is read only inside
     * the consuming call, so reusing one scratch across frames cannot alias
     * retained state. The {@link View} form above keeps its defensive
     * clones for callers that hold the view itself.
     */
    public static FrustumPlanes extractPlanes(CameraPose origin, Matrix4fc projection, Matrix4fc modelView,
                                              DepthConvention depthConvention, float[] viewProjOut) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(modelView, "modelView");
        Objects.requireNonNull(depthConvention, "depthConvention");
        Objects.requireNonNull(viewProjOut, "viewProjOut");
        if (viewProjOut.length != 16) {
            throw new IllegalArgumentException("a view matrix has exactly 16 coefficients");
        }
        Matrix4f combined = projection.mul(modelView, MATRIX_SCRATCH.get()[2]);
        float[] viewProj = combined.get(viewProjOut);
        FrustumPlanes planes = FrustumPlanes.permissive();
        Matrix4d determinantInput = DETERMINANT_SCRATCH.get();
        if (usable(projection, determinantInput) && usable(modelView, determinantInput)
                && usable(combined, determinantInput)) {
            float[] coefficients = ARRAY_SCRATCH.get()[1];
            writePlane(viewProj, coefficients, FrustumPlanes.LEFT, 3, 0, 1);
            writePlane(viewProj, coefficients, FrustumPlanes.RIGHT, 3, 0, -1);
            writePlane(viewProj, coefficients, FrustumPlanes.BOTTOM, 3, 1, 1);
            writePlane(viewProj, coefficients, FrustumPlanes.TOP, 3, 1, -1);
            if (depthConvention == DepthConvention.VULKAN_ZERO_TO_ONE) {
                writePlane(viewProj, coefficients, FrustumPlanes.NEAR, 2, 2, 0);
            } else {
                writePlane(viewProj, coefficients, FrustumPlanes.NEAR, 3, 2, 1);
            }
            writePlane(viewProj, coefficients, FrustumPlanes.FAR, 3, 2, -1);
            planes = FrustumPlanes.of(coefficients);
        }
        return planes;
    }

    private static boolean usable(Matrix4fc matrix, Matrix4d determinantInput) {
        // Use double for the determinant so a finite scale does not overflow or
        // underflow during the singularity test.
        return matrix.isFinite() && determinantInput.set(matrix).determinant() != 0.0;
    }

    private static Matrix4f matrix(float[] values, Matrix4f dest) {
        if (values.length != 16) {
            throw new IllegalArgumentException("a view matrix has exactly 16 coefficients");
        }
        // Use scalar setters for heap arrays, matching the backend's JOML input path.
        return dest.set(
                values[0], values[1], values[2], values[3],
                values[4], values[5], values[6], values[7],
                values[8], values[9], values[10], values[11],
                values[12], values[13], values[14], values[15]);
    }

    private static void writePlane(float[] matrix, float[] planes, int plane,
                                   int row, int otherRow, int sign) {
        int base = plane * 4;
        for (int column = 0; column < 4; column++) {
            int offset = column * 4;
            planes[base + column] = matrix[offset + row] + sign * matrix[offset + otherRow];
        }
    }
}
