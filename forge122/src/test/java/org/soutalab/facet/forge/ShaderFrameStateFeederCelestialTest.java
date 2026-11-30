package org.soutalab.facet.forge;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The celestial and shadow seats of diagnosis T0-4c/4d, pinned on the feeder's pure
 * math: the sun/moon vectors are view-space directions on the Iris phase (celestial 0
 * is the noon zenith, not the +X horizon), tilted by the pack's sun path rotation;
 * the shadow view never degenerates at the zenith; and the shadow frustum the
 * environment builds (projection * view rotation, planes relative to the shadow
 * pose) actually contains the player the pose was displaced from - the pair the old
 * composition (projection * the full, translated model view, still evaluated
 * pose-relative) displaced by the light offset a second time, which at world
 * coordinates far from the origin put the whole frustum in the wrong place.
 */
class ShaderFrameStateFeederCelestialTest {

    private static final float EPS = 1e-4f;

    private static void assertVec(Vector3f actual, float x, float y, float z, float eps) {
        assertEquals(x, actual.x, eps, "x of " + actual);
        assertEquals(y, actual.y, eps, "y of " + actual);
        assertEquals(z, actual.z, eps, "z of " + actual);
    }

    @Test
    void sunDirectionFollowsTheIrisPhase() {
        // Celestial 0 is noon: the sun stands at the zenith. The old feeder formula
        // (cos a, sin a, 0) put it on the +X horizon at noon - a 90 degree phase error.
        assertVec(ShaderFrameStateFeeder.sunDirectionWorld(0.0f, 0.0f), 0f, 1f, 0f, EPS);
        assertVec(ShaderFrameStateFeeder.sunDirectionWorld(0.25f, 0.0f), -1f, 0f, 0f, EPS);
        assertVec(ShaderFrameStateFeeder.sunDirectionWorld(0.5f, 0.0f), 0f, -1f, 0f, EPS);
        assertVec(ShaderFrameStateFeeder.sunDirectionWorld(0.75f, 0.0f), 1f, 0f, 0f, EPS);
    }

    @Test
    void scalarAnglesRunAQuarterCycleAheadOfTheGameAngle() {
        // The pack scalar seat (diagnosis PACK-WAVE4-BSL seat B): at noon -
        // worldTime 6000, where the game's celestial angle is 0 - the supplied
        // angle is 0.25, the value the packs' time derivations (day brightness,
        // shadow fade) read as midday; at midnight - worldTime 18000, game
        // angle 0.5 - it is 0.75. The raw game angle read as midnight at noon.
        assertEquals(0.25f, ShaderFrameStateFeeder.packScalarAngle(0.0f), EPS);
        assertEquals(0.75f, ShaderFrameStateFeeder.packScalarAngle(0.5f), EPS);
        // The cycle wraps into [0, 1): the game's 0.75 reads 0.0, its 0.9 reads 0.15.
        assertEquals(0.0f, ShaderFrameStateFeeder.packScalarAngle(0.75f), EPS);
        assertEquals(0.15f, ShaderFrameStateFeeder.packScalarAngle(0.9f), EPS);
    }

    @Test
    void sunPathRotationTiltsTheNoonSun() {
        float rho = -40.0f;
        double rad = Math.toRadians(rho);
        Vector3f dir = ShaderFrameStateFeeder.sunDirectionWorld(0.0f, rho);
        assertVec(dir, 0f, (float) Math.cos(rad), (float) -Math.sin(rad), EPS);
    }

    @Test
    void noonSunStandsAtTheViewSpaceZenith() {
        ShaderFrameState state = new ShaderFrameState();
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.0f);
        // Identity model view: view space is world space, the sun at the zenith.
        assertVec(state.sunPosition, 0f, 100f, 0f, 1e-3f);
        assertVec(state.moonPosition, 0f, -100f, 0f, 1e-3f);
        assertVec(state.shadowLightPosition, 0f, 100f, 0f, 1e-3f);
        assertVec(state.upPosition, 0f, 100f, 0f, 1e-3f);
    }

    @Test
    void sunPositionsArePhaseTrueInViewSpace() {
        ShaderFrameState state = new ShaderFrameState();
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.25f);
        assertVec(state.sunPosition, -100f, 0f, 0f, 1e-3f);
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.75f);
        assertVec(state.sunPosition, 100f, 0f, 0f, 1e-3f);
    }

    @Test
    void celestialVectorsAreCarriedByTheModelView() {
        ShaderFrameState state = new ShaderFrameState();
        state.gbufferModelView.set(new Matrix4f().rotateZ((float) Math.toRadians(90.0)));
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.0f);
        // The noon zenith (0, 100, 0) under a +90 degree Z rotation reads (-100, 0, 0):
        // the vector lives in view space, not in an unrotated world frame.
        assertVec(state.sunPosition, -100f, 0f, 0f, 1e-3f);

        ShaderFrameState tilted = new ShaderFrameState();
        tilted.gbufferModelView.set(new Matrix4f().rotateX((float) Math.toRadians(90.0)));
        ShaderFrameStateFeeder.fillCelestialAndShadow(tilted, 0.3f);
        assertVec(tilted.upPosition, 0f, 0f, 100f, 1e-3f);
    }

    @Test
    void shadowLightFollowsTheMoonAtNight() {
        ShaderFrameState state = new ShaderFrameState();
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.6f);
        assertTrue(state.moonPosition.y > 0.0f,
                "the moon is up at celestial 0.6, moonPosition=" + state.moonPosition);
        assertVec(state.shadowLightPosition,
                state.moonPosition.x, state.moonPosition.y, state.moonPosition.z, 0.0f);
    }

    @Test
    void shadowMatricesStayFiniteAcrossTheDay() {
        float[] celestials = {0.0f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.75f, 0.875f};
        float[] rotations = {0.0f, -40.0f, 30.0f};
        float[] flat = new float[16];
        for (float celestial : celestials) {
            for (float rotation : rotations) {
                ShaderFrameState state = new ShaderFrameState();
                state.sunPathRotation = rotation;
                ShaderFrameStateFeeder.fillCelestialAndShadow(state, celestial);
                state.shadowModelView.get(flat);
                for (float v : flat) {
                    assertTrue(Float.isFinite(v), "shadowModelView not finite at celestial "
                            + celestial + ", rotation " + rotation);
                }
                state.shadowModelViewInverse.get(flat);
                for (float v : flat) {
                    assertTrue(Float.isFinite(v), "shadowModelViewInverse not finite at celestial "
                            + celestial + ", rotation " + rotation);
                }
            }
        }
    }

    @Test
    void shadowFrustumContainsThePlayerUnderThePoseConvention() {
        // Far from the world origin, where the old double displacement was gross.
        ShaderFrameState state = new ShaderFrameState();
        state.cameraPosition.set(1000.0, 64.0, -2000.0);
        state.sunPathRotation = -40.0f;
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.15f);

        Vector3f lightDir = ShaderFrameStateFeeder.shadowLightDirectionWorld(0.15f, -40.0f);
        float distance = state.shadowDistance;
        CameraPose pose = ShaderFrameStateFeeder.shadowCameraPose(
                state.cameraPosition, lightDir, distance);
        FrustumPlanes frustum = environmentShadowFrustum(state, lightDir);

        // The player, relative to the pose (the culling stage's convention): inside.
        double relX = state.cameraPosition.x - pose.x();
        double relY = state.cameraPosition.y - pose.y();
        double relZ = state.cameraPosition.z - pose.z();
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            assertTrue(frustum.signedDistance(plane, relX, relY, relZ) >= 0.0f,
                    "player outside plane " + plane + " of the shadow frustum");
        }
        // A point behind the shadow camera (past the pose, along the light): outside.
        assertTrue(frustum.signedDistance(FrustumPlanes.NEAR,
                lightDir.x * 10.0, lightDir.y * 10.0, lightDir.z * 10.0) < 0.0f,
                "a point behind the shadow camera reads inside the near plane");
        // A point far to the side of the shadow box: outside some side plane.
        Vector3f side = new Vector3f(lightDir).cross(new Vector3f(0f, 1f, 0f));
        if (side.length() < 0.1f) {
            side = new Vector3f(lightDir).cross(new Vector3f(1f, 0f, 0f));
        }
        side.normalize();
        double sideX = relX + side.x * distance * 3.0;
        double sideY = relY + side.y * distance * 3.0;
        double sideZ = relZ + side.z * distance * 3.0;
        boolean anyOutside = false;
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            anyOutside |= frustum.signedDistance(plane, sideX, sideY, sideZ) < 0.0f;
        }
        assertTrue(anyOutside, "a point three extents to the side reads inside the frustum");
    }

    @Test
    void shadowFrustumDepthFollowsThePackFarPlane() {
        // The far plane is the pack's own directive value on the state (the
        // pre-directive form derived it as twice the shadow distance).
        ShaderFrameState state = new ShaderFrameState();
        state.shadowDistance = 256.0f;
        state.shadowFarPlane = 512.0f;
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.15f);
        Vector3f lightDir = ShaderFrameStateFeeder.shadowLightDirectionWorld(0.15f, 0.0f);
        FrustumPlanes frustum = environmentShadowFrustum(state, lightDir);

        // Depth 1.9 * 256 along the view axis from the pose: inside the far plane.
        float inside = -1.9f * 256.0f;
        assertTrue(frustum.signedDistance(FrustumPlanes.FAR,
                lightDir.x * inside, lightDir.y * inside, lightDir.z * inside) >= 0.0f,
                "depth 486 of a 256-extent shadow reads beyond the far plane");
        // Depth 2.1 * 256: beyond it.
        float beyond = -2.1f * 256.0f;
        assertFalse(frustum.signedDistance(FrustumPlanes.FAR,
                lightDir.x * beyond, lightDir.y * beyond, lightDir.z * beyond) >= 0.0f,
                "depth 538 of a 256-extent shadow reads inside the far plane");
    }

    @Test
    void shadowSnapDeltaRoundsTheViewAxesToTheIntervalGrid() {
        // EXE-07: the texel snap carries the camera into the shadow view frame,
        // rounds x/y to the interval grid and carries the difference back; the
        // depth axis is never snapped.
        org.joml.Matrix3f identity = new org.joml.Matrix3f();
        org.joml.Vector3d delta = ShaderFrameStateFeeder.shadowSnapDeltaWorld(
                identity, new org.joml.Vector3d(10.3, 64.7, -5.2), 2.0f);
        assertEquals(-0.3, delta.x, 1e-9);
        assertEquals(-0.7, delta.y, 1e-9);
        assertEquals(0.0, delta.z, 1e-9);
        // A camera already on the grid does not move.
        org.joml.Vector3d still = ShaderFrameStateFeeder.shadowSnapDeltaWorld(
                identity, new org.joml.Vector3d(10.0, 64.0, -5.2), 2.0f);
        assertEquals(0.0, still.length(), 1e-12);
    }

    @Test
    void shadowSnapDeltaIsZeroWhenTheIntervalDisablesSnapping() {
        org.joml.Matrix3f identity = new org.joml.Matrix3f();
        org.joml.Vector3d camera = new org.joml.Vector3d(10.3, 64.7, -5.2);
        assertEquals(0.0, ShaderFrameStateFeeder.shadowSnapDeltaWorld(
                identity, camera, 0.0f).length(), 0.0);
        assertEquals(0.0, ShaderFrameStateFeeder.shadowSnapDeltaWorld(
                identity, camera, -2.0f).length(), 0.0);
        assertEquals(0.0, ShaderFrameStateFeeder.shadowSnapDeltaWorld(
                identity, camera, Float.NaN).length(), 0.0);
    }

    @Test
    void shadowProjectionUsesThePacksFovAndPlanes() {
        // EXE-07: a declared shadow fov switches the orthographic box to a
        // perspective frustum of square aspect on the pack's own planes.
        ShaderFrameState state = new ShaderFrameState();
        state.shadowFov = 90.0f;
        state.shadowNearPlane = 1.0f;
        state.shadowFarPlane = 300.0f;
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.15f);
        // 1 / tan(45 degrees) = 1 on both axes of the square frustum.
        assertEquals(1.0f, state.shadowProjection.m00(), 1e-3f);
        assertEquals(state.shadowProjection.m00(), state.shadowProjection.m11(), 1e-6f);
        // The perspective depth row: -(far + near) / (far - near).
        assertEquals(-(301.0f / 299.0f), state.shadowProjection.m22(), 1e-4f);
    }

    @Test
    void shadowProjectionStaysOrthographicWithoutAFov() {
        // EXE-07: without an fov the projection stays the orthographic box,
        // now bounded by the pack's near/far planes instead of the derived far.
        ShaderFrameState state = new ShaderFrameState();
        state.shadowDistance = 160.0f;
        state.shadowNearPlane = 0.05f;
        state.shadowFarPlane = 256.0f;
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.15f);
        assertEquals(1.0f / 160.0f, state.shadowProjection.m00(), 1e-6f);
        assertEquals(1.0f / 160.0f, state.shadowProjection.m11(), 1e-6f);
        assertEquals(-2.0f / (256.0f - 0.05f), state.shadowProjection.m22(), 1e-5f);
    }

    /** The environment's composition: projection * the view rotation only (T0-4c). */
    private static FrustumPlanes environmentShadowFrustum(ShaderFrameState state, Vector3f lightDir) {
        Matrix4f combined = new Matrix4f(state.shadowProjection)
                .mul(ShaderFrameStateFeeder.shadowViewRotation(lightDir));
        return ShaderFrameStateFeeder.frustumFromMatrix(combined);
    }
}
