package org.soutalab.facet.forge;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Celestial angle normalization: the scalar seat wrapped the angle into
 * [0, 1) but the sun-direction and shadow-rotation seats fed the raw angle
 * to float rotations, so a large finite angle from a modded provider read
 * as one time of day in {@code sunAngle} and pointed the sun vector
 * elsewhere, and a non-finite angle poisoned every celestial uniform and
 * shadow matrix with NaN. All three seats now share one normalization;
 * non-finite reads as the noon default.
 */
class ShaderFrameStateFeederCelestialNormalizeContractTest {

    private static final float EPS = 1e-4f;

    @Test
    void scalarAngleWrapsAndRefusesNonFinite() {
        assertEquals(0.25f, ShaderFrameStateFeeder.packScalarAngle(2.0f), EPS);
        assertEquals(0.5f, ShaderFrameStateFeeder.packScalarAngle(-0.75f), EPS);
        assertEquals(0.25f, ShaderFrameStateFeeder.packScalarAngle(Float.NaN), EPS);
        assertEquals(0.25f, ShaderFrameStateFeeder.packScalarAngle(Float.POSITIVE_INFINITY), EPS);
        // Neighbour: ordinary angles are unchanged.
        assertEquals(0.75f, ShaderFrameStateFeeder.packScalarAngle(0.5f), EPS);
        assertEquals(0.0f, ShaderFrameStateFeeder.packScalarAngle(0.75f), EPS);
    }

    @Test
    void sunDirectionAgreesWithTheScalarAngle() {
        // 16777216 whole cycles is noon, the same answer the scalar seat gives.
        Vector3f huge = ShaderFrameStateFeeder.sunDirectionWorld(16777216.0f, 0.0f);
        assertEquals(0.0f, huge.x, EPS);
        assertEquals(1.0f, huge.y, EPS);
        assertEquals(0.0f, huge.z, EPS);
        Vector3f nan = ShaderFrameStateFeeder.sunDirectionWorld(Float.NaN, 0.0f);
        assertEquals(0.0f, nan.x, EPS);
        assertEquals(1.0f, nan.y, EPS);
        assertEquals(0.0f, nan.z, EPS);
        // Neighbour: sunset still sets in the west.
        Vector3f sunset = ShaderFrameStateFeeder.sunDirectionWorld(0.25f, 0.0f);
        assertEquals(-1.0f, sunset.x, EPS);
        assertEquals(0.0f, sunset.y, EPS);
    }

    @Test
    void shadowRotationWrapsWithTheDirection() {
        Matrix4f noon = ShaderFrameStateFeeder.shadowViewRotation(0.0f, 0.0f);
        Matrix4f huge = ShaderFrameStateFeeder.shadowViewRotation(16777216.0f, 0.0f);
        assertArrayEquals(noon.get(new float[16]), huge.get(new float[16]), EPS);
        Matrix4f nan = ShaderFrameStateFeeder.shadowViewRotation(Float.NaN, 0.0f);
        assertArrayEquals(noon.get(new float[16]), nan.get(new float[16]), EPS);
    }
}
