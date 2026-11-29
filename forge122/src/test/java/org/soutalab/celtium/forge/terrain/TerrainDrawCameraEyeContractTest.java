package org.soutalab.celtium.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * The terrain draw's camera-Y contract, pinned after the draw-y-displacement defect of
 * 2026-11-29: the stored slab held the selection stone as a unit cube, yet at draw time its
 * texture rendered displaced upward out of its (correctly placed) selection box, entities
 * looked buried in the ground, and the measured shift was exactly +1.62 - the standing eye
 * height.
 * <p>
 * The backend ({@code VulkanBackendAdapter.celtium$lane1PrepareFrame}) strips the model-view
 * translation and re-derives every terrain vertex position from the pose the draw call hands
 * it. Relative to the feet origin vanilla's renderBlockLayer arguments carry, the only content
 * of that stripped translation is the eye-height offset, so the pose paired with the
 * translation-free matrix must be the eye position. These pins hold both halves of the
 * contract: the arithmetic (interpolate the feet, then add the entity's eye height) and the
 * wiring (the mixin seat actually routes the draw's Y through it with the entity's own
 * eye height, the same value vanilla's camera setup used).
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
    void theBackendStillPairsThePoseWithTheTranslationFreeMatrix() throws Exception {
        String adapter = Files.readString(findRepoFile(ADAPTER, "../" + ADAPTER));
        assertTrue(adapter.contains("mvZero.m31(0.0f)"),
                "the premise of the eye contract: the backend zeroes the model-view translation");
        assertTrue(adapter.contains("CameraPose(cameraX, cameraY, cameraZ"),
                "the premise of the eye contract: the frame pose is built from the draw "
                        + "call's camera arguments, so those arguments must carry the eye");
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
