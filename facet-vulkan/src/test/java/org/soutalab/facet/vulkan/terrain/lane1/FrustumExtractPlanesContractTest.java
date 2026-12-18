package org.soutalab.facet.vulkan.terrain.lane1;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract for the #1822 next48 unwrapped form of {@link FrustumExtractor}:
 * {@code extractPlanes} delivers exactly the view-projection and planes the
 * {@code View} form delivers for the same inputs, the returned planes are a
 * fresh immutable value per call (reusing the caller's view-projection
 * scratch for a second extraction cannot disturb the first call's planes,
 * which the frontend retains as the frame frustum), and a wrong-sized
 * scratch is rejected. Executes the production extraction path; no device
 * is used.
 */
class FrustumExtractPlanesContractTest {

    private static final CameraPose POSE = new CameraPose(10.0, 64.0, -30.0, 0.0f, 0.0f);

    private static Matrix4f projection(float scale) {
        Matrix4f matrix = new Matrix4f();
        matrix.m00(scale);
        matrix.m11(scale * 1.5f);
        matrix.m22(scale * 0.5f);
        matrix.m33(1.0f);
        return matrix;
    }

    private static Matrix4f modelView() {
        Matrix4f matrix = new Matrix4f();
        matrix.m00(1.0f);
        matrix.m11(1.0f);
        matrix.m22(1.0f);
        matrix.m33(1.0f);
        return matrix;
    }

    @Test
    void deliversTheSameValuesAsTheViewForm() {
        FrustumExtractor.View view = FrustumExtractor.extract(POSE, projection(2.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
        float[] scratch = new float[16];
        FrustumPlanes planes = FrustumExtractor.extractPlanes(POSE, projection(2.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, scratch);

        assertArrayEquals(view.viewProj(), scratch, 0.0f);
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            for (int component = 0; component < 4; component++) {
                assertEquals(view.planes().coefficient(plane, component),
                        planes.coefficient(plane, component), 0.0f);
            }
        }
    }

    @Test
    void scratchReuseDoesNotDisturbTheFirstPlanes() {
        float[] scratch = new float[16];
        FrustumPlanes first = FrustumExtractor.extractPlanes(POSE, projection(2.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, scratch);
        float[] firstCoefficients = new float[FrustumPlanes.FLOAT_COUNT];
        for (int i = 0; i < FrustumPlanes.FLOAT_COUNT; i++) {
            firstCoefficients[i] = first.coefficient(i / 4, i % 4);
        }

        FrustumPlanes second = FrustumExtractor.extractPlanes(POSE, projection(3.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, scratch);

        assertNotSame(first, second);
        for (int i = 0; i < FrustumPlanes.FLOAT_COUNT; i++) {
            assertEquals(firstCoefficients[i], first.coefficient(i / 4, i % 4), 0.0f);
        }
    }

    @Test
    void mutatingTheScratchAfterTheCallDoesNotLeakIntoThePlanes() {
        float[] scratch = new float[16];
        FrustumPlanes planes = FrustumExtractor.extractPlanes(POSE, projection(2.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, scratch);
        float near = planes.coefficient(FrustumPlanes.NEAR, 2);
        Arrays.fill(scratch, -1.0f);
        assertEquals(near, planes.coefficient(FrustumPlanes.NEAR, 2), 0.0f);
    }

    @Test
    void singularTransformFallsBackToPermissivePlanes() {
        float[] scratch = new float[16];
        FrustumPlanes planes = FrustumExtractor.extractPlanes(POSE, new Matrix4f().zero(), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, scratch);
        assertEquals(FrustumPlanes.permissive(), planes);
    }

    @Test
    void rejectsAWrongSizedScratch() {
        assertThrows(IllegalArgumentException.class, () -> FrustumExtractor.extractPlanes(
                POSE, projection(2.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, new float[15]));
        assertThrows(NullPointerException.class, () -> FrustumExtractor.extractPlanes(
                POSE, projection(2.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE, null));
    }
}
