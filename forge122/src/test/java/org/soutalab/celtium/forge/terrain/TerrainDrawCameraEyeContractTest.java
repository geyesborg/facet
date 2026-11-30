package org.soutalab.celtium.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import net.minecraft.util.math.Vec3d;

import org.junit.jupiter.api.Test;

/**
 * The terrain draw's camera contract, pinned after the draw-y-displacement defect of
 * 2026-11-29: the stored slab held the selection stone as a unit cube, yet at draw time its
 * texture rendered displaced upward out of its (correctly placed) selection box, entities
 * looked buried in the ground, and the measured shift was exactly +1.62 - the standing eye
 * height. Extended for the selection-frame offset measured on 2026-11-30: the terrain
 * viewpoint sat exactly 0.05 behind the model-view's effective viewpoint along the view
 * axis, so the terrain rendered a fraction small inside the (correctly placed) selection
 * box.
 * <p>
 * The backend ({@code VulkanBackendAdapter.celtium$lane1PrepareFrame}) strips the model-view
 * translation and re-derives every terrain vertex position from the pose the draw call hands
 * it. Relative to the feet origin vanilla's renderBlockLayer arguments carry, that stripped
 * translation has two contents, not one: the eye-height offset, and - in first person only -
 * the 0.05 camera nudge {@code EntityRenderer.orientCamera} applies along the view
 * direction. The pose paired with the translation-free matrix must therefore be the
 * model-view's effective viewpoint: the eye position, advanced by the nudge in first
 * person. These pins hold both halves of the contract: the arithmetic (interpolate the
 * feet, add the entity's eye height, then advance along its look vector when in first
 * person) and the wiring (the mixin seat actually routes the draw's pose through both
 * helpers, with the entity's own eye height and look vector and vanilla's own
 * first-person condition).
 */
class TerrainDrawCameraEyeContractTest {

    private static final String MIXIN =
            "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/terrain/RenderGlobalMixin.java";
    private static final String ADAPTER =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java";

    // The eye height arrives as a float (Entity.getEyeHeight), so expectations carry a
    // float-conversion tolerance rather than an exact decimal delta.
    private static final double TOLERANCE = 1e-6;

    @Test
    void theDiscriminatorSceneYieldsTheEyePosition() {
        // The XA discriminator scene: feet at y=12, standing eye height 1.62. The selection
        // box (drawn through the matrices) fit the projection from eye y=13.62; the terrain
        // pose must be that same 13.62, not the feet 12.0 the arguments carry.
        assertEquals(13.62, CeltiumTerrainDriver.interpolatedEyeY(12.0, 12.0, 0.5, 1.62f), TOLERANCE);
    }

    @Test
    void theEyeOffsetAppliesAfterInterpolation() {
        assertEquals(10.0 + 1.62, CeltiumTerrainDriver.interpolatedEyeY(10.0, 14.0, 0.0, 1.62f), TOLERANCE);
        assertEquals(11.0 + 1.62, CeltiumTerrainDriver.interpolatedEyeY(10.0, 14.0, 0.25, 1.62f), TOLERANCE);
        assertEquals(14.0 + 1.62, CeltiumTerrainDriver.interpolatedEyeY(10.0, 14.0, 1.0, 1.62f), TOLERANCE);
    }

    @Test
    void zeroEyeHeightDegeneratesToTheFeetInterpolation() {
        assertEquals(11.0, CeltiumTerrainDriver.interpolatedEyeY(10.0, 14.0, 0.25, 0.0f), 1e-9);
    }

    @Test
    void theFirstPersonNudgeAdvancesTheEyeAlongTheLookVector() {
        // Looking straight down -Z: the nudge moves the origin 0.05 toward -Z and
        // leaves X and Y alone.
        double[] origin = CeltiumTerrainDriver.effectiveCameraOrigin(
                10.0, 13.62, 20.0, new Vec3d(0.0, 0.0, -1.0), true);
        assertEquals(10.0, origin[0], 1e-9);
        assertEquals(13.62, origin[1], 1e-9);
        assertEquals(20.0 - 0.05, origin[2], 1e-9);
    }

    @Test
    void theNudgeAppliesPerComponentOfAPitchedLook() {
        // A unit look vector with a downward pitch: every component advances by
        // 0.05 * look, so the advance stays on the view axis at any pitch.
        double[] origin = CeltiumTerrainDriver.effectiveCameraOrigin(
                10.0, 13.62, 20.0, new Vec3d(0.6, -0.8, 0.0), true);
        assertEquals(10.0 + 0.05 * 0.6, origin[0], 1e-9);
        assertEquals(13.62 + 0.05 * -0.8, origin[1], 1e-9);
        assertEquals(20.0, origin[2], 1e-9);
    }

    @Test
    void thirdPersonKeepsTheBareEyePosition() {
        // Vanilla applies the nudge only in first person; third person must pass the
        // eye position through untouched, look vector notwithstanding.
        double[] origin = CeltiumTerrainDriver.effectiveCameraOrigin(
                10.0, 13.62, 20.0, new Vec3d(0.0, 0.0, -1.0), false);
        assertEquals(10.0, origin[0], 0.0);
        assertEquals(13.62, origin[1], 0.0);
        assertEquals(20.0, origin[2], 0.0);
    }

    @Test
    void theMixinRoutesTheDrawYThroughTheEyeHelper() throws Exception {
        String mixin = Files.readString(findRepoFile(MIXIN, "../" + MIXIN));
        assertTrue(mixin.contains("CeltiumTerrainDriver.interpolatedEyeY("),
                "renderBlockLayer computes the terrain draw's camera Y through the eye helper");
        assertTrue(mixin.contains("entityIn.getEyeHeight()"),
                "the eye offset is the view entity's own eye height, the value vanilla's "
                        + "camera setup paired with these arguments");
        assertFalse(mixin.contains(
                "double d4 = entityIn.lastTickPosY + (entityIn.posY - entityIn.lastTickPosY) * partialTicks;"),
                "the plain feet interpolation no longer feeds the terrain draw directly");
    }

    @Test
    void theMixinRoutesTheDrawOriginThroughTheNudgeHelper() throws Exception {
        String mixin = Files.readString(findRepoFile(MIXIN, "../" + MIXIN));
        assertTrue(mixin.contains("CeltiumTerrainDriver.effectiveCameraOrigin("),
                "renderBlockLayer routes the terrain draw's pose through the nudge helper");
        assertTrue(mixin.contains("entityIn.getLook((float) partialTicks)"),
                "the nudge direction is the view entity's interpolated look vector, built "
                        + "from the same pitch/yaw orientCamera rotates by");
        assertTrue(mixin.contains("this.mc.gameSettings.thirdPersonView == 0"),
                "the nudge condition is vanilla's own first-person branch");
        assertTrue(mixin.contains(
                "this.renderer.drawChunkLayer(blockLayerIn, cameraOrigin[0], cameraOrigin[1], cameraOrigin[2]);"),
                "the draw receives the effective viewpoint, not the bare eye position");
    }

    @Test
    void theBackendStillPairsThePoseWithTheTranslationFreeMatrix() throws Exception {
        String adapter = Files.readString(findRepoFile(ADAPTER, "../" + ADAPTER));
        assertTrue(adapter.contains("mvZero.m31(0.0f)"),
                "the premise of the eye contract: the backend zeroes the model-view translation");
        assertTrue(adapter.contains("CameraPose(cameraX, cameraY, cameraZ"),
                "the premise of the eye contract: the frame pose is built from the draw "
                        + "call's camera arguments, so those arguments must carry the "
                        + "effective viewpoint");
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
