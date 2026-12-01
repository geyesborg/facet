package org.soutalab.facet.forge;

import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.util.math.AxisAlignedBB;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

/**
 * The shadow viewpoint as an {@link ICamera} (R-176 ruling (b),
 * NEON-R176-RULING-2026-12-01): wraps the feeder's {@code ShadowCamera} - the
 * pose and the six culling planes built from the frame's fed shadow matrices -
 * in the culling interface the tile entity dispatcher walks already speak.
 * The main pass culls with the game's own frustum; the shadow supply sweep
 * culls with this one, and nothing else about the drive changes (the GL
 * matrices and both dispatchers' viewer state stay at the main viewpoint, so
 * the captured payloads sit in the same space as the main pass' captures).
 * <p>
 * The planes are pose-relative (the {@link FrustumPlanes} convention: a point
 * is evaluated after subtracting the view's world origin), so the test shifts
 * each box corner by the camera position first. The position starts at the
 * shadow pose's origin - the same origin the feeder's frustum was built
 * against - and {@link #setPosition} moves it exactly as the vanilla frustum's
 * does, should a caller re-seat the camera.
 * <p>
 * The box test is the positive-vertex form: per plane, the corner farthest
 * along the plane's normal decides - if even that corner is outside, the box
 * is outside; a box straddling a plane passes. That is the conservative
 * reading the vanilla frustum gives (a straddling box is drawn), and it makes
 * an infinite render box (a corner at infinity makes every plane evaluation
 * non-negative or NaN, and NaN is not {@code < 0}) always pass, as it does on
 * the main path.
 */
public final class ShadowFrustumCamera implements ICamera {

    private final FrustumPlanes frustum;
    private double positionX;
    private double positionY;
    private double positionZ;

    ShadowFrustumCamera(FrustumPlanes frustum, CameraPose pose) {
        this.frustum = frustum;
        this.positionX = pose.x();
        this.positionY = pose.y();
        this.positionZ = pose.z();
    }

    /** The shadow camera over one fed frame state (the feeder's raw-angle build). */
    public static ShadowFrustumCamera of(ShaderFrameState state) {
        ShaderFrameStateFeeder.ShadowCamera shadow = ShaderFrameStateFeeder.shadowCameraOf(state);
        return new ShadowFrustumCamera(shadow.frustum(), shadow.pose());
    }

    @Override
    public void setPosition(double x, double y, double z) {
        this.positionX = x;
        this.positionY = y;
        this.positionZ = z;
    }

    @Override
    public boolean isBoundingBoxInFrustum(AxisAlignedBB box) {
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            double cornerX = frustum.coefficient(plane, 0) >= 0.0f ? box.maxX : box.minX;
            double cornerY = frustum.coefficient(plane, 1) >= 0.0f ? box.maxY : box.minY;
            double cornerZ = frustum.coefficient(plane, 2) >= 0.0f ? box.maxZ : box.minZ;
            if (frustum.signedDistance(plane,
                    cornerX - positionX, cornerY - positionY, cornerZ - positionZ) < 0.0f) {
                return false;
            }
        }
        return true;
    }
}
