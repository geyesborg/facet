package org.soutalab.facet.forge;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The feeder's derived supplies (bundle L-H): the camera position recovered
 * from the model view is the point the frame is viewed from, the lightning
 * position is camera-relative player space, and the player gauges are the
 * packs' normalized [0, 1] values.
 */
class ShaderFrameStateFeederCameraTest {

    @Test
    void cameraPositionRecoversTheLookAtEye() {
        Matrix4f view = new Matrix4f().lookAt(
                10.0f, 64.0f, -20.0f,
                0.0f, 60.0f, 0.0f,
                0.0f, 1.0f, 0.0f);
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(view);
        assertNotNull(position);
        assertEquals(10.0, position.x, 1e-3);
        assertEquals(64.0, position.y, 1e-3);
        assertEquals(-20.0, position.z, 1e-3);
    }

    @Test
    void identityModelViewViewsFromTheOrigin() {
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(new Matrix4f());
        assertNotNull(position);
        assertEquals(0.0, position.x, 1e-6);
        assertEquals(0.0, position.y, 1e-6);
        assertEquals(0.0, position.z, 1e-6);
    }

    @Test
    void translatedModelViewInvertsToTheCamera() {
        // A view matrix translating the world by -camera is a camera at +camera.
        Matrix4f view = new Matrix4f().translation(-5.0f, -64.0f, 30.0f);
        Vector3d position = ShaderFrameStateFeeder.cameraPositionFromModelView(view);
        assertNotNull(position);
        assertEquals(5.0, position.x, 1e-4);
        assertEquals(64.0, position.y, 1e-4);
        assertEquals(-30.0, position.z, 1e-4);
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
