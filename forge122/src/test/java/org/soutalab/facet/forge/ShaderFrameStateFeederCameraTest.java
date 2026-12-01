package org.soutalab.facet.forge;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The feeder's derived supplies (bundle L-H): the camera position is the
 * view entity's interpolated feet plus the offset the model view's inverse
 * carries, the lightning position is camera-relative player space, and the
 * player gauges are the packs' normalized [0, 1] values.
 * <p>
 * The model views in the vanilla-form tests are stacked exactly the way
 * {@code EntityRenderer.orientCamera} stacks them - local terms only (the
 * 0.05 nudge or the third-person boom, the pitch rotation, the yaw+180
 * rotation, the -eyeHeight drop) and NO world translation - because that is
 * the form the feeder actually samples. A matrix of that form inverts to a
 * near-origin offset; only feet + offset is the world camera position.
 */
class ShaderFrameStateFeederCameraTest {

    private static final float EYE_HEIGHT = 1.62f;

    /** The first-person stack: nudge, pitch, yaw+180, -eyeHeight. */
    private static Matrix4f firstPersonView(float pitchDeg, float yawDeg) {
        return new Matrix4f()
                .translate(0.0f, 0.0f, 0.05f)
                .rotateX((float) Math.toRadians(pitchDeg))
                .rotateY((float) Math.toRadians(yawDeg + 180.0f))
                .translate(0.0f, -EYE_HEIGHT, 0.0f);
    }

    @Test
    void firstPersonVanillaFormComposesFeetPlusOffset() {
        // Yaw -90: the 0.05 nudge, rotated back into world axes, lands on +X;
        // the eye height lands on +Y. Anything but feet + (0.05, 1.62, 0) -
        // the offset alone, or eye + offset (eye height counted twice) - is
        // the defect this pins.
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(
                firstPersonView(0.0f, -90.0f), 100.5, 64.0, -200.5);
        assertNotNull(position);
        assertEquals(100.55, position.x, 1e-3);
        assertEquals(65.62, position.y, 1e-3);
        assertEquals(-200.5, position.z, 1e-3);
    }

    @Test
    void firstPersonPitchedVanillaFormComposesFeetPlusOffset() {
        // Pitch 30, yaw -180 (so yaw+180 is the identity): the offset is
        // eye - R^-1 * nudge = (0, 1.62 - 0.05*sin(30), -0.05*cos(30)).
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(
                firstPersonView(30.0f, -180.0f), -40.5, 70.0, 12.5);
        assertNotNull(position);
        assertEquals(-40.5, position.x, 1e-3);
        assertEquals(71.595, position.y, 1e-3);
        assertEquals(12.4567, position.z, 1e-3);
    }

    @Test
    void thirdPersonBoomComposesFeetPlusOffset() {
        // Third person (view 1): orientCamera's compensating rotations cancel
        // and the boom is a plain translate(0, 0, -distance) ahead of the
        // pitch / yaw+180 / -eyeHeight tail. At yaw 0, pitch 0 the camera
        // sits the boom length behind the eye: feet + (0, 1.62, -4).
        Matrix4f view = new Matrix4f()
                .translate(0.0f, 0.0f, -4.0f)
                .rotateX(0.0f)
                .rotateY((float) Math.PI)
                .translate(0.0f, -EYE_HEIGHT, 0.0f);
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(
                view, 10.0, 70.0, 10.0);
        assertNotNull(position);
        assertEquals(10.0, position.x, 1e-3);
        assertEquals(71.62, position.y, 1e-3);
        assertEquals(6.0, position.z, 1e-3);
    }

    @Test
    void identityModelViewViewsFromTheFeet() {
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(
                new Matrix4f(), 3.0, 64.0, -7.0);
        assertNotNull(position);
        assertEquals(3.0, position.x, 1e-6);
        assertEquals(64.0, position.y, 1e-6);
        assertEquals(-7.0, position.z, 1e-6);
    }

    // The lookAt / world-translation forms this suite used to pin were
    // removed (T-6): a lookAt(worldEye, worldTarget) or a bare world
    // translation is not a matrix orientCamera ever produces, and pinning
    // the derivation against them certified it for inputs that never occur
    // while the real stack went untested at scale. The fixture's real-stack
    // cases below replace them, the world-border case included.

    @Test
    void worldBorderFixtureComposesFeetPlusOffset() {
        VanillaOrientCameraFixture.Case camera = VanillaOrientCameraFixture.standardCases().get(4);
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(
                VanillaOrientCameraFixture.modelView(camera),
                camera.feetX(), camera.feetY(), camera.feetZ());
        Vector3d eye = VanillaOrientCameraFixture.expectedEye(camera);
        assertNotNull(position);
        assertEquals(eye.x, position.x, 1e-3);
        assertEquals(eye.y, position.y, 1e-3);
        assertEquals(eye.z, position.z, 1e-3);
    }

    @Test
    void thirdPersonFrontFixtureComposesFeetPlusOffset() {
        VanillaOrientCameraFixture.Case camera = VanillaOrientCameraFixture.standardCases().get(3);
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(
                VanillaOrientCameraFixture.modelView(camera),
                camera.feetX(), camera.feetY(), camera.feetZ());
        Vector3d eye = VanillaOrientCameraFixture.expectedEye(camera);
        assertNotNull(position);
        assertEquals(eye.x, position.x, 1e-3);
        assertEquals(eye.y, position.y, 1e-3);
        assertEquals(eye.z, position.z, 1e-3);
    }

    @Test
    void degenerateModelViewYieldsNoPosition() {
        // A zero matrix inverts to non-finite entries: no position, and the
        // feeder falls back to the view entity's eye.
        assertNull(ShaderFrameStateFeeder.cameraPositionFromModelView(
                new Matrix4f().zero(), 3.0, 64.0, -7.0));
    }

    @Test
    void lightningPositionIsCameraRelativeWithTheFlagSet() {
        Vector4f bolt = ShaderFrameStateFeeder.lightningBoltPositionOf(
                105.0, 70.0, -15.0, new Vector3d(100.0, 64.0, -20.0));
        assertEquals(5.0f, bolt.x, 1e-6f);
        assertEquals(6.0f, bolt.y, 1e-6f);
        assertEquals(5.0f, bolt.z, 1e-6f);
        assertEquals(1.0f, bolt.w, 1e-6f);
    }

    @Test
    void gaugesNormalizeAndClamp() {
        assertEquals(0.5f, ShaderFrameStateFeeder.normalizedGauge(10.0f, 20.0f), 1e-6f);
        assertEquals(1.0f, ShaderFrameStateFeeder.normalizedGauge(300.0f, 300.0f), 1e-6f);
        assertEquals(1.0f, ShaderFrameStateFeeder.normalizedGauge(25.0f, 20.0f), 1e-6f);
        assertEquals(0.0f, ShaderFrameStateFeeder.normalizedGauge(0.0f, 20.0f), 1e-6f);
        assertEquals(0.0f, ShaderFrameStateFeeder.normalizedGauge(10.0f, 0.0f), 1e-6f);
    }
}
