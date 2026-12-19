package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Execution and wiring contracts for the vanilla terrain transient-transparency /
 * disocclusion flicker fix:
 *
 * <ol>
 *   <li>1-pass temporal Hi-Z has no second-pass disocclusion redraw, so
 *       {@link Lane1TerrainFrontend#facet$shouldGuardTemporalHiZ} must guard
 *       whenever the camera translates, rotates, changes FOV, switches mode, or
 *       terrain geometry changes ({@code storeGeneration != pyramidStoreGeneration}),
 *       while keeping Hi-Z active on genuinely static frames.</li>
 *   <li>{@link SectionVisibilityGraph} and {@link TerrainDrawStage} main-pose
 *       hysteresis reuse must keep its worst-case plane shift strictly inside the
 *       1.0-block AABB padding across render distances up to RD=16, and the
 *       above/below-world BFS seed loops must apply the same 1.0-block pad.</li>
 * </ol>
 */
class TemporalHiZDisocclusionGuardContractTest {

    private static float[] identityViewProj() {
        return new float[]{
                1.0f, 0.0f, 0.0f, 0.0f,
                0.0f, 1.5f, 0.0f, 0.0f,
                0.0f, 0.0f, -1.0f, -1.0f,
                0.0f, 0.0f, -0.1f, 0.0f
        };
    }

    @Test
    void staticCameraWithUnchangedStoreIsNotGuarded() {
        float[] vp = identityViewProj();
        assertFalse(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, true, vp, vp.clone(),
                10.0, 64.0, 20.0,
                10.0, 64.0, 20.0,
                42L, 42L),
                "identical pose, viewProj, and store generation must keep Hi-Z active");
    }

    @Test
    void firstFrameWithNoPreviousCameraIsNotGuarded() {
        float[] vp = identityViewProj();
        assertFalse(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, false, vp, vp.clone(),
                0.0, 0.0, 0.0,
                100.0, 64.0, 200.0,
                -1L, 1L),
                "first frame has no prior camera; switchedMode=false does not trigger guard");
    }

    @Test
    void smallCameraTranslationGuardsTemporalHiZ() {
        float[] vp = identityViewProj();
        assertTrue(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, true, vp, vp.clone(),
                10.0, 64.0, 20.0,
                10.05, 64.0, 20.0,
                42L, 42L),
                "walking/strafing 0.05 blocks can disocclude terrain behind a nearby corner");
    }

    @Test
    void smallCameraRotationOrFovChangeGuardsTemporalHiZ() {
        float[] prev = identityViewProj();
        float[] rotated = prev.clone();
        rotated[0] += 0.005f;
        assertTrue(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, true, prev, rotated,
                10.0, 64.0, 20.0,
                10.0, 64.0, 20.0,
                42L, 42L),
                "camera rotation must guard 1-pass temporal Hi-Z");

        float[] fovChanged = prev.clone();
        fovChanged[5] *= 1.05f;
        assertTrue(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, true, prev, fovChanged,
                10.0, 64.0, 20.0,
                10.0, 64.0, 20.0,
                42L, 42L),
                "FOV change (e.g. sprint zoom) must guard 1-pass temporal Hi-Z");
    }

    @Test
    void terrainStoreGenerationChangeGuardsTemporalHiZ() {
        float[] vp = identityViewProj();
        assertTrue(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, true, vp, vp.clone(),
                10.0, 64.0, 20.0,
                10.0, 64.0, 20.0,
                42L, 43L),
                "block break/place changes store generation and can expose occluded terrain");
    }

    @Test
    void modeSwitchAndNaNMatrixGuardTemporalHiZ() {
        float[] prev = identityViewProj();
        assertTrue(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                true, true, prev, prev.clone(),
                10.0, 64.0, 20.0,
                10.0, 64.0, 20.0,
                42L, 42L),
                "mode switch must guard Hi-Z");

        float[] nanVp = prev.clone();
        nanVp[2] = Float.NaN;
        assertTrue(Lane1TerrainFrontend.facet$shouldGuardTemporalHiZ(
                false, true, prev, nanVp,
                10.0, 64.0, 20.0,
                10.0, 64.0, 20.0,
                42L, 42L),
                "NaN in viewProj must conservatively guard Hi-Z");
    }

    @Test
    void frontendWiresTemporalGuardAndSkipsWastedVanillaBuildWhenGuarded() throws IOException {
        Path path = Paths.get("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        if (!Files.exists(path)) {
            path = Paths.get("src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        }
        String src = Files.readString(path);
        int first = src.indexOf("hiZGuarded = facet$shouldGuardTemporalHiZ(");
        assertTrue(first >= 0, "vanilla prepareFrame must call facet$shouldGuardTemporalHiZ");
        int second = src.indexOf("hiZGuarded = facet$shouldGuardTemporalHiZ(", first + 1);
        assertTrue(second > first, "pack recordMainCullDispatchFromWorld must also call facet$shouldGuardTemporalHiZ");
        assertTrue(src.contains("if (!hiZExplicitlyForced && (hiZGuarded || !vanillaHiZGate.shouldBuild()))"),
                "vanilla recordHiZBuild must skip wasted pyramid builds on guarded frames");
    }

    /**
     * A 0.001 normal tilt on the left frustum plane shifts the plane by ~0.19 blocks
     * at 192 blocks (RD=12); combined with a 0.6-block camera shift and 0.4-block d
     * shift, the old (0.002f, 0.75f) hysteresis tolerance reused a stale visible bitset
     * that missed sections entering the frustum. The tightened tolerance must rebuild.
     */
    @Test
    void visibilityGraphHysteresisDoesNotPinStaleSetOnDistantFrustumTilt() {
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        List<PackedAxisQuad> quads = List.of(
                PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0));
        SectionGeometry geometry = new SectionGeometry(quads, List.of(), List.of(),
                List.of(), List.of(), List.of(), new short[0]);
        // Camera in (0,0,0), corridor along +Z to section (0,0,12) (~192 blocks away)
        for (int z = 0; z <= 12; z++) {
            store.upload(0, 0, z, geometry, 1L);
        }
        // Target section just to the left at (-1,0,12), world x in [-16, 0], z in [192, 208]
        store.upload(-1, 0, 12, geometry, 1L);

        // Plane: x + 0.01*z + d >= 0. At cam (8, 8, 8):
        // Section (-1,0,12) relative max x = -8, max z = 200.
        // Before: normal = (1, 0, 0.03), d = 0.0 -> max dot = -8 + 1 (pad) + 0.03*201 = -0.97 < 0 (outside).
        // After:  normal = (1, 0, 0.031), d = 0.65 -> delta normal = 0.001 (< old 0.002), delta d = 0.65 (< old 0.75).
        //         At (-1,0,12): max dot = -8 + 0.031*200 + 0.65 = -1.15... wait, use +0.0355 -> let's pick exact values:
        // Before: normal = (1, 0, 0.035), d = 0.0 -> padded max dot = (-8 + 1) + 0.035*(200 + 1) = -7 + 7.035? Too close.
        // Use normal = (1, 0, 0.034), d = 0.0 -> padded max dot = -7 + 0.034*201 = -0.166 < 0 (OUTSIDE).
        // After (same camera, tilted by 0.001 in nz and +0.65 in d):
        // normal = (1, 0, 0.035), d = 0.65 -> unpadded max dot = -8 + 0.035*200 + 0.65 = -0.35? Use d = 1.2? No, delta d <= 0.75.
        // Wait: unpadded max dot with normal=(1,0,0.0355), d=0.65 (delta normal=0.0015 < 0.002, delta d=0.65 < 0.75):
        // Before: normal=(1,0,0.034), d=0.0 -> padded max dot = (-8+1) + 0.034*201 = -0.166 < 0 (OUTSIDE).
        // After:  normal=(1,0,0.0355), d=0.65 -> unpadded max dot = -8 + 0.0355*200 + 0.65 = -0.25... add 0.5 to camX:
        // Move cam from x=8.4 to x=7.9 (dx = -0.5, within 0.75 hysteresis!):
        // Before at camX=8.4: rel max x = -8.4, padded = -7.4; with nz=0.036, d=0.0 -> -7.4 + 0.036*201 = -0.164 < 0 (OUTSIDE).
        // After  at camX=7.9: rel max x = -7.9; with nz=0.0375 (delta=0.0015), d=0.65 (delta=0.65) -> unpadded -7.9 + 0.0375*200 + 0.65 = +0.25 > 0 (INSIDE!).
        FrustumPlanes beforeFrustum = leftTiltedPlane(0.036f, 0.0f);
        FrustumPlanes afterFrustum = leftTiltedPlane(0.0375f, 0.65f);
        CameraPose beforePose = new CameraPose(8.4, 8.0, 8.0, 0.0f, 0.0f);
        CameraPose afterPose = new CameraPose(7.9, 8.0, 8.0, 0.0f, 0.0f);

        TerrainSectionStore.SlotView view = store.snapshotSlotView();
        SectionVisibilityGraph fresh = new SectionVisibilityGraph();
        int[] freshBits = fresh.computeMainVisibility(view, afterPose, afterFrustum);
        int freshCount = fresh.lastMainVisibleCount();

        SectionVisibilityGraph cached = new SectionVisibilityGraph();
        cached.computeMainVisibility(view, beforePose, beforeFrustum);
        int[] afterBits = cached.computeMainVisibility(view, afterPose, afterFrustum);
        assertEquals(freshCount, cached.lastMainVisibleCount(),
                "distant frustum tilt + sub-block move must not reuse a stale visibility bitset");
        for (int s = 0; s < view.slotHighWater; s++) {
            boolean expected = (freshBits[s >>> 5] & (1 << (s & 31))) != 0;
            boolean actual = (afterBits[s >>> 5] & (1 << (s & 31))) != 0;
            assertEquals(expected, actual, "slot " + s + " visibility mismatch after frustum tilt");
        }
    }

    private static FrustumPlanes leftTiltedPlane(float nz, float d) {
        float[] c = new float[FrustumPlanes.FLOAT_COUNT];
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            c[plane * 4 + 3] = 1000.0f;
        }
        c[FrustumPlanes.LEFT * 4] = 1.0f;
        c[FrustumPlanes.LEFT * 4 + 1] = 0.0f;
        c[FrustumPlanes.LEFT * 4 + 2] = nz;
        c[FrustumPlanes.LEFT * 4 + 3] = d;
        return FrustumPlanes.of(c);
    }
}
