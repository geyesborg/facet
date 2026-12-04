package org.soutalab.facet.forge;

import net.minecraft.util.math.AxisAlignedBB;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shadow culling camera's box test (R-176 Slice 2): the feeder's planes
 * are pose-relative, so the adapter evaluates each box against the six planes
 * after shifting by the pose origin - a box inside the volume passes, a box
 * beyond one plane fails, a straddling box passes (the conservative reading
 * the vanilla frustum gives), and an infinite render box always passes.
 */
class ShadowFrustumCameraTest {

    /** The six planes of the axis-aligned volume [-10, 10] on every axis, in FrustumPlanes order. */
    private static FrustumPlanes cubeFrustum() {
        return FrustumPlanes.of(new float[]{
                1, 0, 0, 10,   // left:   x >= -10
                -1, 0, 0, 10,  // right:  x <= 10
                0, 1, 0, 10,   // bottom: y >= -10
                0, -1, 0, 10,  // top:    y <= 10
                0, 0, 1, 10,   // near:   z >= -10
                0, 0, -1, 10,  // far:    z <= 10
        });
    }

    private static ShadowFrustumCamera cameraAt(double x, double y, double z) {
        return new ShadowFrustumCamera(cubeFrustum(), new CameraPose(x, y, z, 0.0f, 0.0f));
    }

    @Test
    void boxInsideTheVolumePassesAndBoxBeyondOnePlaneFails() {
        ShadowFrustumCamera camera = cameraAt(0, 0, 0);
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(0, 0, 0, 1, 1, 1)));
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(-10, -10, -10, 10, 10, 10)),
                "the volume itself is inside");
        assertFalse(camera.isBoundingBoxInFrustum(new AxisAlignedBB(20, 0, 0, 21, 1, 1)),
                "beyond the right plane");
        assertFalse(camera.isBoundingBoxInFrustum(new AxisAlignedBB(0, 0, -30, 1, 1, -20)),
                "beyond the near plane");
        assertFalse(camera.isBoundingBoxInFrustum(new AxisAlignedBB(0, -15, 0, 1, -11, 1)),
                "below the bottom plane");
    }

    @Test
    void boxStraddlingAPlanePasses() {
        ShadowFrustumCamera camera = cameraAt(0, 0, 0);
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(9, 0, 0, 15, 1, 1)),
                "crossing the right plane is drawn, as on the vanilla frustum");
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(-15, -15, -15, -9, -9, -9)),
                "crossing the left/bottom/near corner is drawn");
    }

    @Test
    void thePoseOriginShiftsTheVolume() {
        ShadowFrustumCamera camera = cameraAt(100, 64, 100);
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(100, 64, 100, 101, 65, 101)));
        assertFalse(camera.isBoundingBoxInFrustum(new AxisAlignedBB(0, 0, 0, 1, 1, 1)),
                "the world origin is a hundred blocks from this pose's volume");
    }

    @Test
    void setPositionReseatsTheVolume() {
        ShadowFrustumCamera camera = cameraAt(100, 0, 0);
        assertFalse(camera.isBoundingBoxInFrustum(new AxisAlignedBB(0, 0, 0, 1, 1, 1)));
        camera.setPosition(0, 0, 0);
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(0, 0, 0, 1, 1, 1)));
    }

    @Test
    void supplyDistanceMeasuresClosestBoundsFromTheMainEye() {
        ShadowFrustumCamera camera = new ShadowFrustumCamera(cubeFrustum(),
                new CameraPose(100, 160, -200, 0.0f, 90.0f), 100, 64, -200, 5.0f);
        assertTrue(camera.isWithinSupplyDistance(new AxisAlignedBB(103, 64, -196, 120, 65, -190)));
        assertFalse(camera.isWithinSupplyDistance(new AxisAlignedBB(103, 64, -195, 120, 65, -190)));
        assertFalse(camera.isWithinSupplyDistance(new AxisAlignedBB(100, 160, -200, 101, 161, -199)));
        assertTrue(camera.isWithinSupplyDistance(new AxisAlignedBB(
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)));
        assertTrue(cameraAt(100, 64, -200).isWithinSupplyDistance(
                new AxisAlignedBB(200, 200, 200, 201, 201, 201)));
    }

    @Test
    void infiniteRenderBoxAlwaysPasses() {
        ShadowFrustumCamera camera = cameraAt(0, 0, 0);
        assertTrue(camera.isBoundingBoxInFrustum(new AxisAlignedBB(
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)));
    }
}
