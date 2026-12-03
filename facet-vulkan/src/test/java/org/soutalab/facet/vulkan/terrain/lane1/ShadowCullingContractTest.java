package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PACK-TOGGLES-WIRE-FIX-2026-12-01: the shadow culling seat's mode contract.
 * The pack's {@code shadow.culling} mode and {@code frustum.culling} switch
 * were parsed and dropped; {@link TerrainCullStage#shadowSectionVisible} is
 * their consumption seat, and each mode must keep and cull exactly what the
 * grammar says - culling is an optimisation, so every mode is a conservative
 * keep-test, but a mode that keeps everything (or culls like another mode)
 * is not wired, it is decorative.
 *
 * <p>The frustums here are hand-built axis boxes in pose-relative space:
 * a section is inside when every plane's value at its AABB is non-negative
 * for at least one corner.
 */
class ShadowCullingContractTest {

    private static final CameraPose ORIGIN = new CameraPose(0, 0, 0, 0, 0);

    /** A frustum box of half-extent {@code e} around the pose origin. */
    private static FrustumPlanes box(float e) {
        return FrustumPlanes.of(new float[]{
                1, 0, 0, e, -1, 0, 0, e,
                0, 1, 0, e, 0, -1, 0, e,
                0, 0, 1, e, 0, 0, -1, e});
    }

    private static SectionDesc section(int x, int y, int z) {
        return new SectionDesc(x, y, z, 0, 0, 0, 0, 0, 0, SectionDesc.NO_AUXILIARY,
                SectionDesc.NO_MID_TEXCOORD);
    }

    /** Section (0,0,0): world 0..16 on each axis, overlapping the ±10 box. */
    private static final SectionDesc INSIDE = section(0, 0, 0);
    /** Section (5,0,0): world 80..96 on x, fully outside the ±10 box. */
    private static final SectionDesc OUTSIDE = section(5, 0, 0);

    private static boolean visible(ShadowCulling culling, SectionDesc desc) {
        return TerrainCullStage.shadowSectionVisible(culling, box(10), ORIGIN,
                box(10), ORIGIN, 160.0f, desc);
    }

    @Test
    void defaultModeIsThePlainShadowFrustumTest() {
        assertTrue(visible(ShadowCulling.DEFAULTS, INSIDE));
        assertFalse(visible(ShadowCulling.DEFAULTS, OUTSIDE));
    }

    @Test
    void distanceModeKeepsEverythingInsideTheShadowVolume() {
        ShadowCulling distance = new ShadowCulling(ShadowCulling.Mode.DISTANCE, true, 0.0f);
        assertTrue(visible(distance, INSIDE));
        // shadow.culling=false disables the distance culling layer; it does not
        // resurrect sections outside the shadow volume itself - in a real frame
        // the frustum IS the shadow distance's own box, so nothing within the
        // shadow distance is outside it. (This test's ±10 frustum against a 160
        // shadow distance is the artificial case: OUTSIDE is outside the volume.)
        assertFalse(visible(distance, OUTSIDE),
                "outside the shadow volume the trivial reject still applies");
    }

    @Test
    void frustumCullingOffStillAppliesTheShadowVolumeReject() {
        // frustum.culling=false disables the culling layers (the ADVANCED sweep
        // below), not the render volume's trivial reject: OUTSIDE writes no
        // fragment into the shadow map whatever the switch says.
        ShadowCulling off = new ShadowCulling(ShadowCulling.Mode.DEFAULT, false, 0.0f);
        assertTrue(visible(off, INSIDE));
        assertFalse(visible(off, OUTSIDE),
                "frustum.culling=false does not resurrect sections outside the shadow volume");
        ShadowCulling offAdvanced = new ShadowCulling(ShadowCulling.Mode.ADVANCED, false, 0.0f);
        assertTrue(visible(offAdvanced, INSIDE));
        assertFalse(visible(offAdvanced, OUTSIDE));
    }

    @Test
    void safeZoneKeepsSectionsWithinVoxelDistanceOfThePlayer() {
        ShadowCulling near = new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 100.0f);
        assertTrue(visible(near, OUTSIDE),
                "80 blocks from the player is inside a 100-block safe zone: culling disabled there");
        assertTrue(visible(near, INSIDE));

        ShadowCulling far = new ShadowCulling(ShadowCulling.Mode.SAFE_ZONE, true, 10.0f);
        assertFalse(visible(far, OUTSIDE),
                "outside the safe zone the shadow-frustum culling is retained");
        assertTrue(visible(far, INSIDE));
    }

    @Test
    void advancedModeCullsCastersThatCannotCastIntoTheView() {
        // The shadow frustum is wide open, so the plain test keeps everything;
        // the main view is the ±10 box and the light travels along +x (the
        // shadow pose's forward: yaw -90, pitch 0). A caster behind the view
        // (negative x) throws its shadow into the view and stays; a caster
        // beyond the view (positive x) throws its shadow further away and is
        // culled even though the light's frustum contains it.
        CameraPose lightAlongPlusX = new CameraPose(0, 0, 0, -90.0f, 0.0f);
        ShadowCulling advanced = new ShadowCulling(ShadowCulling.Mode.ADVANCED, true, 0.0f);

        assertTrue(TerrainCullStage.shadowSectionVisible(advanced,
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, section(-5, 0, 0)),
                "a caster up-light of the view can cast into it");
        assertTrue(TerrainCullStage.shadowSectionVisible(advanced,
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, INSIDE),
                "a caster inside the view casts into it");
        assertFalse(TerrainCullStage.shadowSectionVisible(advanced,
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, OUTSIDE),
                "a caster down-light of the view cannot cast into it");
        // The same geometry under DEFAULT keeps the down-light caster: the
        // view sweep is the ADVANCED mode's own addition, not a global change.
        assertTrue(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, OUTSIDE));
    }

    @Test
    void advancedModeStillAppliesTheShadowFrustumTest() {
        // A caster outside the shadow frustum casts nothing into the shadow
        // map at all, whatever it could do to the view.
        CameraPose lightAlongPlusX = new CameraPose(0, 0, 0, -90.0f, 0.0f);
        ShadowCulling advanced = new ShadowCulling(ShadowCulling.Mode.ADVANCED, true, 0.0f);
        assertFalse(TerrainCullStage.shadowSectionVisible(advanced,
                box(10), lightAlongPlusX, box(1000), ORIGIN, 200.0f, OUTSIDE));
    }
}
