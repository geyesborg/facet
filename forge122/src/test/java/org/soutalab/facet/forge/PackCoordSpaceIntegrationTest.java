package org.soutalab.facet.forge;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainCullStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The CS-1 coordinate convention, pinned end to end over the
 * {@link VanillaOrientCameraFixture} suite: the feeder's derivation
 * ({@link ShaderFrameStateFeeder#applyCameraAndGbufferMatrices}) must pair
 * the absolute eye with the eye-relative pure-rotation gbuffer model view so
 * that every consumer identity holds numerically -
 * <ul>
 *   <li>the model view's translation column is exactly zero;</li>
 *   <li>(1a) {@code gbufferModelView * (absWorld - cameraPosition)} equals
 *       {@code rawMV * (absWorld - feet)} - the pack terrain fetch's premise;</li>
 *   <li>(1b) the pack frustum (planes of {@code proj * gbufferModelView},
 *       posed at the eye) classifies sections exactly like the clip-space
 *       reference over {@code proj * rawMV};</li>
 *   <li>(1c) {@code (gbufferModelViewInverse * viewPos) + cameraPosition}
 *       reconstructs the absolute world point - the composite/deferred
 *       premise;</li>
 *   <li>(1d/1e) the terrain shadow form {@code shadowModelView * (absWorld -
 *       cameraPosition)} equals the Lane 2 entity shadow form
 *       {@code shadowModelView * gbufferModelViewInverse * (entityMV * v)};</li>
 *   <li>(TAA) the previous-frame pair carries the same convention across a
 *       first-person to third-person switch, so the motion derivation
 *       reproduces the previous frame's view position exactly;</li>
 *   <li>(Weather) the weather feed is taken off the eye, not the feet.</li>
 * </ul>
 * Tolerances: 1e-3 for the near-origin cases, 1e-3 also at the world border -
 * the model view is feet-relative, so its float entries stay small however
 * far the feet stand from the origin; only the double camera composition
 * carries the large coordinate, exactly.
 */
class PackCoordSpaceIntegrationTest {

    private static final double TOLERANCE = 1e-3;

    @Test
    void theConventionHoldsForEveryFixtureCase() {
        for (VanillaOrientCameraFixture.Case camera : VanillaOrientCameraFixture.standardCases()) {
            runCase(camera);
        }
    }

    private static void runCase(VanillaOrientCameraFixture.Case camera) {
        Matrix4f rawModelView = VanillaOrientCameraFixture.modelView(camera);
        Matrix4f projection = VanillaOrientCameraFixture.projection();
        Vector3d feet = new Vector3d(camera.feetX(), camera.feetY(), camera.feetZ());
        Vector3d eye = VanillaOrientCameraFixture.expectedEye(camera);

        ShaderFrameState state = new ShaderFrameState();
        Matrix4f previousModelView = new Matrix4f();
        Matrix4f previousProjection = new Matrix4f();
        ShaderFrameStateFeeder.applyCameraAndGbufferMatrices(state, rawModelView, projection,
                feet.x, feet.y, feet.z, camera.eyeHeight(), true,
                previousModelView, previousProjection);

        // The camera is the exact eye the stack encodes.
        assertEquals(eye.x, state.cameraPosition.x, TOLERANCE, camera.name() + " camera x");
        assertEquals(eye.y, state.cameraPosition.y, TOLERANCE, camera.name() + " camera y");
        assertEquals(eye.z, state.cameraPosition.z, TOLERANCE, camera.name() + " camera z");

        // The gbuffer model view is a pure rotation: translation exactly zero.
        assertEquals(0.0f, state.gbufferModelView.m30(), 0.0f, camera.name() + " m30");
        assertEquals(0.0f, state.gbufferModelView.m31(), 0.0f, camera.name() + " m31");
        assertEquals(0.0f, state.gbufferModelView.m32(), 0.0f, camera.name() + " m32");

        // A world point twenty blocks ahead of the eye and a few off axis:
        // near enough that every frame of the case sees it, far enough that
        // an eye-offset error moves it by whole blocks.
        Vector3f forward = new Matrix4f(rawModelView).invert()
                .transformDirection(new Vector3f(0.0f, 0.0f, -1.0f));
        Vector3d world = new Vector3d(eye)
                .add(new Vector3d(forward).mul(20.0))
                .add(3.0, -2.0, 5.0);

        // (1a) The two routes to view space agree.
        Vector3f viaGbuffer = state.gbufferModelView.transformPosition(
                relativeTo(world, state.cameraPosition));
        Vector3f viaRaw = rawModelView.transformPosition(relativeTo(world, feet));
        assertVectorEquals(viaRaw, viaGbuffer, camera.name() + " (1a)");

        // (1c) The composite reconstruction returns the absolute point.
        Vector3d reconstructed = new Vector3d(
                state.gbufferModelViewInverse.transformPosition(new Vector3f(viaGbuffer)))
                .add(state.cameraPosition);
        assertEquals(world.x, reconstructed.x, TOLERANCE, camera.name() + " (1c) x");
        assertEquals(world.y, reconstructed.y, TOLERANCE, camera.name() + " (1c) y");
        assertEquals(world.z, reconstructed.z, TOLERANCE, camera.name() + " (1c) z");

        // (1b) The pack frustum classifies sections like the clip reference.
        assertFrustumAgreement(camera, state, rawModelView, projection, feet);

        // (1d/1e) The terrain and entity shadow forms agree. The celestial
        // fill runs over the just-derived state, as in production.
        ShaderFrameStateFeeder.fillCelestialAndShadow(state, 0.25f);
        Vector3f terrainShadow = state.shadowModelView.transformPosition(
                relativeTo(world, state.cameraPosition));
        Vector3f entityView = rawModelView.transformPosition(relativeTo(world, feet));
        Vector3f entityShadow = state.shadowModelView.transformPosition(
                state.gbufferModelViewInverse.transformPosition(new Vector3f(entityView)));
        assertVectorEquals(terrainShadow, entityShadow, camera.name() + " (1d/1e)");

        // (Weather) The feed is the eye's, in the prologue's own terms.
        state.worldTime = 6000L;
        ShaderFrameStateFeeder.applyWeatherParams(state, 0.1f, 0.5f);
        assertEquals((float) (Math.floor(eye.x) - eye.x), state.weatherParams0.x, 1e-4f,
                camera.name() + " weather x");
        assertEquals((float) -eye.y, state.weatherParams0.y, 1e-3f,
                camera.name() + " weather y");
        assertEquals((float) (Math.floor(eye.z) - eye.z), state.weatherParams0.z, 1e-4f,
                camera.name() + " weather z");
        assertEquals((float) (eye.x - Math.floor(eye.x)), state.weatherParams1.x, 1e-4f,
                camera.name() + " weather frac x");
        assertEquals((float) (eye.z - Math.floor(eye.z)), state.weatherParams1.y, 1e-4f,
                camera.name() + " weather frac z");
    }

    @Test
    void motionDerivationSurvivesAFirstToThirdPersonSwitch() {
        // Two consecutive frames at the same feet: first person, then a
        // third-person back boom at a new yaw/pitch. The second frame's
        // previous pair must reproduce the first frame's view position of a
        // fixed world point through the packs' motion identity, with no
        // velocity spike from the camera-mode switch itself.
        VanillaOrientCameraFixture.Case first = new VanillaOrientCameraFixture.Case(
                "taa frame 1", 100.5, 64.0, -200.5, -90.0f, 0.0f, 0.0f, 0.05f, false, 1.62f);
        VanillaOrientCameraFixture.Case second = new VanillaOrientCameraFixture.Case(
                "taa frame 2", 100.5, 64.0, -200.5, 37.0f, 23.0f, 0.0f, -3.7f, false, 1.62f);
        Matrix4f projection = VanillaOrientCameraFixture.projection();

        ShaderFrameState state = new ShaderFrameState();
        Matrix4f previousModelView = new Matrix4f();
        Matrix4f previousProjection = new Matrix4f();
        Matrix4f rawFirst = VanillaOrientCameraFixture.modelView(first);
        ShaderFrameStateFeeder.applyCameraAndGbufferMatrices(state, rawFirst, projection,
                first.feetX(), first.feetY(), first.feetZ(), first.eyeHeight(), true,
                previousModelView, previousProjection);
        Matrix4f firstModelView = new Matrix4f(state.gbufferModelView);
        Vector3d firstCamera = new Vector3d(state.cameraPosition);

        Matrix4f rawSecond = VanillaOrientCameraFixture.modelView(second);
        ShaderFrameStateFeeder.applyCameraAndGbufferMatrices(state, rawSecond, projection,
                second.feetX(), second.feetY(), second.feetZ(), second.eyeHeight(), false,
                previousModelView, previousProjection);

        Vector3d eyeSecond = VanillaOrientCameraFixture.expectedEye(second);
        Vector3f forward = new Matrix4f(rawSecond).invert()
                .transformDirection(new Vector3f(0.0f, 0.0f, -1.0f));
        Vector3d world = new Vector3d(eyeSecond)
                .add(new Vector3d(forward).mul(20.0))
                .add(3.0, -2.0, 5.0);

        Vector3f viewNow = state.gbufferModelView.transformPosition(relativeTo(world, state.cameraPosition));
        Vector3f viewPrevExpected = firstModelView.transformPosition(relativeTo(world, firstCamera));
        Vector3f worldFromView = state.gbufferModelViewInverse.transformPosition(new Vector3f(viewNow));
        Vector3f delta = new Vector3f(
                (float) (state.cameraPosition.x - state.previousCameraPosition.x),
                (float) (state.cameraPosition.y - state.previousCameraPosition.y),
                (float) (state.cameraPosition.z - state.previousCameraPosition.z));
        Vector3f viewPrevDerived = state.gbufferPreviousModelView.transformPosition(
                worldFromView.add(delta));
        assertVectorEquals(viewPrevExpected, viewPrevDerived, "taa switch");
    }

    // ------------------------------------------------------------ (1b)

    private static void assertFrustumAgreement(VanillaOrientCameraFixture.Case camera,
                                               ShaderFrameState state, Matrix4f rawModelView,
                                               Matrix4f projection, Vector3d feet) {
        Matrix4f combined = new Matrix4f(projection).mul(state.gbufferModelView);
        FrustumPlanes planes = ShaderFrameStateFeeder.frustumFromMatrix(combined);
        CameraPose pose = new CameraPose(state.cameraPosition.x, state.cameraPosition.y,
                state.cameraPosition.z, camera.yawDegrees(), camera.pitchDegrees());
        Matrix4f referenceCombined = new Matrix4f(projection).mul(rawModelView);

        int eyeSectionX = (int) Math.floor(state.cameraPosition.x / 16.0);
        int eyeSectionY = (int) Math.floor(state.cameraPosition.y / 16.0);
        int eyeSectionZ = (int) Math.floor(state.cameraPosition.z / 16.0);
        int decisive = 0;
        int visible = 0;
        int rejected = 0;
        for (int sx = eyeSectionX - 4; sx <= eyeSectionX + 4; sx++) {
            for (int sy = eyeSectionY - 2; sy <= eyeSectionY + 2; sy++) {
                for (int sz = eyeSectionZ - 4; sz <= eyeSectionZ + 4; sz++) {
                    Boolean reference = clipReference(referenceCombined, feet,
                            sx * 16.0, sy * 16.0, sz * 16.0);
                    if (reference == null) {
                        continue; // behind the eye or inside the boundary margin
                    }
                    decisive++;
                    if (reference) {
                        visible++;
                    } else {
                        rejected++;
                    }
                    boolean actual = TerrainCullStage.sectionVisible(planes, pose,
                            section(sx, sy, sz));
                    assertEquals(reference, actual,
                            camera.name() + " section (" + sx + ", " + sy + ", " + sz + ")");
                }
            }
        }
        assertTrue(decisive > 100, camera.name() + ": only " + decisive + " decisive sections");
        assertTrue(visible > 20 && rejected > 20,
                camera.name() + ": one-sided grid " + visible + "/" + rejected);
    }

    /**
     * The clip-space oracle: transforms the section's corners by
     * {@code proj * rawMV} over feet-relative positions and rejects only when
     * every corner fails the same clip inequality. Null when a corner sits
     * behind the eye or inside the 0.5% boundary margin, where float noise -
     * not the contract - decides.
     */
    private static Boolean clipReference(Matrix4f combined, Vector3d feet,
                                         double minX, double minY, double minZ) {
        boolean[] allOut = new boolean[6];
        java.util.Arrays.fill(allOut, true);
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? minX : minX + 16.0;
            double y = (corner & 2) == 0 ? minY : minY + 16.0;
            double z = (corner & 4) == 0 ? minZ : minZ + 16.0;
            Vector4f clip = combined.transform(new Vector4f(
                    (float) (x - feet.x), (float) (y - feet.y), (float) (z - feet.z), 1.0f));
            float w = clip.w;
            if (w <= 0.5f) {
                return null;
            }
            float margin = 0.001f * w;
            float[] violation = {
                    -clip.x - w, clip.x - w, -clip.y - w, clip.y - w, -clip.z - w, clip.z - w};
            for (int plane = 0; plane < 6; plane++) {
                if (violation[plane] <= margin) {
                    allOut[plane] = false;
                }
            }
        }
        for (boolean out : allOut) {
            if (out) {
                return Boolean.FALSE;
            }
        }
        return Boolean.TRUE;
    }

    private static SectionDesc section(int x, int y, int z) {
        return new SectionDesc(x, y, z, 0, 0, 0, 0, 0, 0, SectionDesc.NO_AUXILIARY,
                SectionDesc.NO_MID_TEXCOORD);
    }

    private static Vector3f relativeTo(Vector3d world, Vector3d origin) {
        return new Vector3f(
                (float) (world.x - origin.x),
                (float) (world.y - origin.y),
                (float) (world.z - origin.z));
    }

    private static void assertVectorEquals(Vector3f expected, Vector3f actual, String label) {
        assertEquals(expected.x, actual.x, TOLERANCE, label + " x");
        assertEquals(expected.y, actual.y, TOLERANCE, label + " y");
        assertEquals(expected.z, actual.z, TOLERANCE, label + " z");
    }
}
