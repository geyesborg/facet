package org.soutalab.facet.forge;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link ShaderFrameStateFeeder#nearPlaneFromProjection} (diagnosis
 * T1-2): the packs' {@code near} uniform is a fact of the frame's projection,
 * recovered from its elements - P[2][3] / (P[2][2] - 1) under the GL perspective
 * form - not the state's 0.05 default the feeder used to leave in place. A
 * projection without the perspective form yields no usable value, which the
 * feeder's guard turns into "keep the previous near".
 */
class ShaderFrameStateFeederNearPlaneTest {

    @Test
    void nearPlaneComesFromTheProjection() {
        Matrix4f perspective = new Matrix4f().perspective(
                (float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 192.0f);
        assertEquals(0.05f,
                ShaderFrameStateFeeder.nearPlaneFromProjection(perspective), 1e-5f);

        Matrix4f closer = new Matrix4f().perspective(
                (float) Math.toRadians(90.0), 1.0f, 0.25f, 512.0f);
        assertEquals(0.25f,
                ShaderFrameStateFeeder.nearPlaneFromProjection(closer), 1e-5f);
    }

    @Test
    void nonPerspectiveProjectionsYieldNoUsableNear() {
        float identity = ShaderFrameStateFeeder.nearPlaneFromProjection(new Matrix4f());
        assertTrue(!(identity > 0.0f) || !Float.isFinite(identity),
                "identity must not yield a usable near, got " + identity);
        float ortho = ShaderFrameStateFeeder.nearPlaneFromProjection(
                new Matrix4f().ortho(0.0f, 1.0f, 0.0f, 1.0f, -1.0f, 1.0f));
        assertTrue(!(ortho > 0.0f) || !Float.isFinite(ortho),
                "ortho must not yield a usable near, got " + ortho);
    }
}
