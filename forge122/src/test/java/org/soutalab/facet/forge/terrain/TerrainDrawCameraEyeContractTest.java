package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The terrain draw's camera contract. The backend
 * ({@code VulkanBackendAdapter.facet$lane1PrepareFrame}) strips the model-view
 * translation and re-derives every terrain vertex position from the pose the
 * draw call hands it, so the pose must be the model-view's own effective
 * viewpoint - the world point the matrix maps to the view origin. The defect
 * history behind the contract: handing the feet position displaced the whole
 * terrain one eye height (+1.62, measured 2026-11-29) against everything drawn
 * through the matrices themselves (entities, the selection box); reconstructing
 * the viewpoint as eye-plus-nudge then left it exactly 0.05 behind the matrix's
 * viewpoint along the view axis (measured 2026-11-30). The reconstruction still
 * missed a third term it could not see at all: the third-person pullback, up to
 * four blocks and shortened by {@code EntityRenderer.orientCamera}'s internal
 * obstacle raycast, which displaced the terrain against Lane 2 by that amount
 * in third person (R2-6).
 * <p>
 * The pinned form therefore derives the viewpoint from the matrix itself
 * ({@code FacetTerrainDriver.viewpointFromModelView}): the matrix already
 * composes the eye height, the first-person nudge, the hurt/bobbing rotations
 * and the pullback, so the derivation returns all of them and the manual
 * eye-height addition and nudge advance are gone - keeping either would count
 * its term twice. These pins hold the arithmetic (a composed matrix yields
 * back exactly the viewpoint it encodes, in first and third person), the
 * degenerate cases (an unwritten or non-finite matrix yields no viewpoint, so
 * the caller keeps its fallback pose), and the wiring (the mixin hands the
 * driver the plain interpolated feet as that fallback, the driver derives the
 * pose from the matrix it already reads, and the backend still pairs the pose
 * with the translation-free matrix).
 */
class TerrainDrawCameraEyeContractTest {

    private static final String MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalMixin.java";
    private static final String DRIVER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";
    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";

    // The matrix arrives as floats, so expectations carry a float-storage tolerance.
    private static final double TOLERANCE = 1e-3;

    @Test
    void theDiscriminatorSceneYieldsTheEyePosition() {
        // The XA discriminator scene: feet at y=12, standing eye height 1.62, so
        // the matrix encodes the viewpoint (0, 13.62, 0) and the derivation must
        // hand back that same 13.62 - not the feet 12.0 the draw arguments carry.
        float[] mv = modelViewEncoding(0.0, 0.0, new double[] {0.0, 13.62, 0.0});
        double[] viewpoint = FacetTerrainDriver.viewpointFromModelView(mv);
        assertEquals(0.0, viewpoint[0], TOLERANCE);
        assertEquals(13.62, viewpoint[1], TOLERANCE);
        assertEquals(0.0, viewpoint[2], TOLERANCE);
    }

    @Test
    void aHalfTurnYawKeepsTheWorldViewpoint() {
        // Rotation must be undone, not ignored: with a 180-degree yaw the same
        // world viewpoint is encoded by a sign-flipped translation.
        double[] eye = {10.0, 13.62, 20.0};
        double[] viewpoint = FacetTerrainDriver.viewpointFromModelView(
                modelViewEncoding(180.0, 0.0, eye));
        assertEquals(eye[0], viewpoint[0], TOLERANCE);
        assertEquals(eye[1], viewpoint[1], TOLERANCE);
        assertEquals(eye[2], viewpoint[2], TOLERANCE);
    }

    @Test
    void theFirstPersonTermsComeFromTheMatrixNotAManualAdvance() {
        // First person, yaw 30 / pitch -20: the encoded viewpoint is the eye
        // position (feet + eye height) advanced 0.05 along the look vector.
        // The derivation must return it whole; the removed helpers added the
        // same terms by hand, which is exactly the double count this form avoids.
        double yaw = 30.0;
        double pitch = -20.0;
        double[] look = lookVector(yaw, pitch);
        double[] viewpoint = {100.5 + 0.05 * look[0], 65.0 + 1.62 + 0.05 * look[1],
                -40.25 + 0.05 * look[2]};
        double[] derived = FacetTerrainDriver.viewpointFromModelView(
                modelViewEncoding(yaw, pitch, viewpoint));
        assertEquals(viewpoint[0], derived[0], TOLERANCE);
        assertEquals(viewpoint[1], derived[1], TOLERANCE);
        assertEquals(viewpoint[2], derived[2], TOLERANCE);
    }

    @Test
    void theThirdPersonPullbackIsRecovered() {
        // Third person: the viewpoint sits 3.7 blocks behind the eye along the
        // look vector (orientCamera's raycast-shortened pullback). The old
        // reconstruction passed the bare eye position through, so this is the
        // term whose absence displaced the terrain by up to four blocks.
        double yaw = -75.0;
        double pitch = 10.0;
        double[] look = lookVector(yaw, pitch);
        double[] viewpoint = {-20.0 - 3.7 * look[0], 80.0 + 1.62 - 3.7 * look[1],
                55.5 - 3.7 * look[2]};
        double[] derived = FacetTerrainDriver.viewpointFromModelView(
                modelViewEncoding(yaw, pitch, viewpoint));
        assertEquals(viewpoint[0], derived[0], TOLERANCE);
        assertEquals(viewpoint[1], derived[1], TOLERANCE);
        assertEquals(viewpoint[2], derived[2], TOLERANCE);
    }

    @Test
    void anUnwrittenMatrixYieldsNoViewpoint() {
        assertNull(FacetTerrainDriver.viewpointFromModelView(new float[16]),
                "an all-zero matrix was never written: no viewpoint, the caller falls back");
    }

    @Test
    void aNonFiniteMatrixYieldsNoViewpoint() {
        float[] mv = modelViewEncoding(0.0, 0.0, new double[] {1.0, 2.0, 3.0});
        mv[12] = Float.NaN;
        assertNull(FacetTerrainDriver.viewpointFromModelView(mv));
    }

    @Test
    void theMixinHandsTheDriverThePlainFeetFallback() throws Exception {
        String mixin = Files.readString(findRepoFile(MIXIN, "../" + MIXIN));
        assertTrue(mixin.contains("this.renderer.drawChunkLayer(blockLayerIn, d3, d4, d5);"),
                "renderBlockLayer hands the draw the interpolated feet position, which "
                        + "the driver keeps only as the fallback pose");
        assertFalse(mixin.contains("interpolatedEyeY"),
                "the manual eye-height addition is removed: the matrix carries the term");
        assertFalse(mixin.contains("effectiveCameraOrigin"),
                "the manual nudge advance is removed: the matrix carries the term");
    }

    @Test
    void theDriverComposesFeetPlusModelViewOffset() throws Exception {
        String driver = Files.readString(findRepoFile(DRIVER, "../" + DRIVER));
        assertTrue(driver.contains("viewpointFromModelView(modelView)"),
                "drawChunkLayer derives the feet-relative offset from the model-view it already reads");
        assertTrue(driver.contains("cameraX + viewpoint[0]")
                        && driver.contains("cameraY + viewpoint[1]")
                        && driver.contains("cameraZ + viewpoint[2]"),
                "vanilla ActiveRenderInfo.MODELVIEW carries no world translation, so drawChunkLayer "
                        + "must compose feet + offset rather than replacing feet with the near-origin offset");
        assertFalse(driver.contains("effectiveCameraOrigin"),
                "the reconstruction helper is gone from the driver");
        assertFalse(driver.contains("interpolatedEyeY"),
                "the eye-height helper is gone from the driver");
    }

    @Test
    void vanillaLocalModelViewOffsetComposesWithNonzeroWorldFeet() {
        // Real vanilla EntityRenderer.orientCamera stacks only local terms (no -posX/-posY/-posZ).
        // For feet at (-36.5, 60.0, 152.5), yaw 30 / pitch -20, eye height 1.62, and 0.05 nudge,
        // viewpointFromModelView returns the local offset and feet + offset is the world camera pose.
        double feetX = -36.5;
        double feetY = 60.0;
        double feetZ = 152.5;
        double yaw = 30.0;
        double pitch = -20.0;
        double[] look = lookVector(yaw, pitch);
        double[] localOffset = {0.05 * look[0], 1.62 + 0.05 * look[1], 0.05 * look[2]};
        double[] derived = FacetTerrainDriver.viewpointFromModelView(
                modelViewEncoding(yaw, pitch, localOffset));
        assertEquals(feetX + localOffset[0], feetX + derived[0], TOLERANCE);
        assertEquals(feetY + localOffset[1], feetY + derived[1], TOLERANCE);
        assertEquals(feetZ + localOffset[2], feetZ + derived[2], TOLERANCE);
    }

    @Test
    void theBackendStillPairsThePoseWithTheTranslationFreeMatrix() throws Exception {
        String adapter = Files.readString(findRepoFile(ADAPTER, "../" + ADAPTER));
        assertTrue(adapter.contains("mvZero.m31(0.0f)"),
                "the premise of the camera contract: the backend zeroes the model-view translation");
        assertTrue(adapter.contains("CameraPose(cameraX, cameraY, cameraZ"),
                "the premise of the camera contract: the frame pose is built from the draw "
                        + "call's camera arguments, so those arguments must carry the "
                        + "effective viewpoint");
    }

    /**
     * A rigid model-view {@code [R | -R*V]} (R = Ry(yaw) * Rx(pitch), the
     * composition orientCamera builds) whose encoded viewpoint is V, stored
     * column-major in the order ActiveRenderInfo keeps.
     */
    private static float[] modelViewEncoding(double yawDeg, double pitchDeg, double[] viewpoint) {
        double[][] r = rotation(yawDeg, pitchDeg);
        float[] mv = new float[16];
        for (int col = 0; col < 3; col++) {
            for (int row = 0; row < 3; row++) {
                mv[col * 4 + row] = (float) r[row][col];
            }
        }
        for (int row = 0; row < 3; row++) {
            mv[12 + row] = (float) -(r[row][0] * viewpoint[0]
                    + r[row][1] * viewpoint[1] + r[row][2] * viewpoint[2]);
        }
        mv[15] = 1.0f;
        return mv;
    }

    /** The look vector of the same yaw/pitch pair: R applied to (0, 0, -1). */
    private static double[] lookVector(double yawDeg, double pitchDeg) {
        double[][] r = rotation(yawDeg, pitchDeg);
        return new double[] {-r[0][2], -r[1][2], -r[2][2]};
    }

    private static double[][] rotation(double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double cy = Math.cos(yaw);
        double sy = Math.sin(yaw);
        double cp = Math.cos(pitch);
        double sp = Math.sin(pitch);
        return new double[][] {
                {cy, sy * sp, sy * cp},
                {0.0, cp, -sp},
                {-sy, cy * sp, cy * cp}};
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
