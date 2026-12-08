package org.soutalab.facet.vulkan.terrain.lane1;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Equivalence contracts for the prodwave22 caller-side frustum lever
 * (q-facet-v040-0788): the JOML overload of {@link FrustumExtractor#extract}
 * must produce bit-identical views to the float[] form it replaces on the
 * per-frame path, and its scratch reuse must not move a retained view.
 */
class ProdWave22FrustumContractTest {

    private static final CameraPose ORIGIN = new CameraPose(12.5, 64.0, -30.25, 0.0f, 0.0f);

    private static Matrix4f projection() {
        return new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 1000.0f, true);
    }

    private static Matrix4f modelView() {
        return new Matrix4f().rotateY(0.7f).rotateX(-0.2f);
    }

    private static float[] flat(Matrix4f matrix) {
        return matrix.get(new float[16]);
    }

    @Test
    void jomlFormMatchesArrayForm() {
        Matrix4f proj = projection();
        Matrix4f view = modelView();
        FrustumExtractor.View viaArrays = FrustumExtractor.extract(
                ORIGIN, flat(proj), flat(view), FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
        FrustumExtractor.View viaJoml = FrustumExtractor.extract(
                ORIGIN, proj, view, FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
        assertArrayEquals(viaArrays.viewProj(), viaJoml.viewProj(), 0.0f);
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            for (int component = 0; component < 4; component++) {
                assertEquals(viaArrays.planes().coefficient(plane, component),
                        viaJoml.planes().coefficient(plane, component), 0.0f);
            }
        }
        assertEquals(ORIGIN, viaJoml.origin());
    }

    @Test
    void jomlFormKeepsSingularFallback() {
        FrustumExtractor.View view = FrustumExtractor.extract(
                ORIGIN, new Matrix4f().zero(), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
        assertSame(FrustumPlanes.permissive(), view.planes());
    }

    @Test
    void retainedViewSurvivesLaterExtracts() {
        FrustumExtractor.View first = FrustumExtractor.extract(
                ORIGIN, projection(), modelView(), FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
        float[] snapshot = first.viewProj();
        FrustumExtractor.extract(ORIGIN, projection().translate(3.0f, 0.0f, 0.0f), modelView(),
                FrustumExtractor.DepthConvention.VULKAN_ZERO_TO_ONE);
        assertArrayEquals(snapshot, first.viewProj(), 0.0f);
    }
}
