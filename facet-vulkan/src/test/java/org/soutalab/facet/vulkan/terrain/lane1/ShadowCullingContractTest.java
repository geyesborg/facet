package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The unified shadow culling contract (design ruling q-facet-v040-0119):
 * {@link TerrainCullStage#shadowSectionVisible} runs one mode-free predicate
 * for every pack - the safe-zone OR bypass, the shadow frustum's trivial
 * reject, and the light-direction-swept main frustum. The pack grammar folds
 * into the single {@link ShadowCulling#safeZoneRadius()} parameter; no
 * grammar value switches the predicate off.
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
    void unifiedPassAlwaysAppliesTheShadowFrustumReject() {
        assertTrue(visible(ShadowCulling.DEFAULTS, INSIDE));
        assertFalse(visible(ShadowCulling.DEFAULTS, OUTSIDE),
                "outside the shadow volume the trivial reject always applies");
    }

    @Test
    void safeZoneKeepsSectionsWithinTheRadiusOfThePlayer() {
        ShadowCulling near = new ShadowCulling(100.0f);
        assertTrue(visible(near, OUTSIDE),
                "80 blocks from the player is inside a 100-block safe zone: kept unconditionally");
        assertTrue(visible(near, INSIDE));

        ShadowCulling far = new ShadowCulling(10.0f);
        assertFalse(visible(far, OUTSIDE),
                "outside the safe zone the unified culling applies as usual");
        assertTrue(visible(far, INSIDE));
    }

    @Test
    void unifiedPassCullsCastersThatCannotCastIntoTheView() {
        // The shadow frustum is wide open, so the plain test keeps everything;
        // the main view is the ±10 box and the light travels along +x (the
        // shadow pose's forward: yaw -90, pitch 0). A caster behind the view
        // (negative x) throws its shadow into the view and stays; a caster
        // beyond the view (positive x) throws its shadow further away and is
        // culled even though the light's frustum contains it. This sweep runs
        // for every pack now, including the undeclared (default) shape.
        CameraPose lightAlongPlusX = new CameraPose(0, 0, 0, -90.0f, 0.0f);

        assertTrue(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, section(-5, 0, 0)),
                "a caster up-light of the view can cast into it");
        assertTrue(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, INSIDE),
                "a caster inside the view casts into it");
        assertFalse(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, OUTSIDE),
                "a caster down-light of the view cannot cast into it");
    }

    @Test
    void safeZoneOverridesTheSweepBehindTheCamera() {
        // I-3: OUTSIDE sits inside the wide shadow frustum but down-light of
        // the view, so the sweep alone culls it; a safe zone covering it keeps
        // it, a smaller one does not.
        CameraPose lightAlongPlusX = new CameraPose(0, 0, 0, -90.0f, 0.0f);
        assertTrue(TerrainCullStage.shadowSectionVisible(new ShadowCulling(100.0f),
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, OUTSIDE),
                "inside the safe zone the section is kept even behind the camera");
        assertFalse(TerrainCullStage.shadowSectionVisible(new ShadowCulling(10.0f),
                        box(1000), lightAlongPlusX, box(10), ORIGIN, 200.0f, OUTSIDE),
                "outside the safe zone radius the sweep culls it");
    }

    @Test
    void unifiedPassStillAppliesTheShadowFrustumTest() {
        // A caster outside the shadow frustum casts nothing into the shadow
        // map at all, whatever it could do to the view.
        CameraPose lightAlongPlusX = new CameraPose(0, 0, 0, -90.0f, 0.0f);
        assertFalse(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                box(10), lightAlongPlusX, box(1000), ORIGIN, 200.0f, OUTSIDE));
    }

    @Test
    void missingMainViewDegradesToTheShadowFrustumAlone() {
        // I-6: no main view -> no exception, and the shadow frustum decides.
        assertDoesNotThrow(() -> {
            assertTrue(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                    box(10), ORIGIN, null, null, 160.0f, INSIDE));
            assertFalse(TerrainCullStage.shadowSectionVisible(ShadowCulling.DEFAULTS,
                    box(10), ORIGIN, null, null, 160.0f, OUTSIDE));
        });
    }

    @Test
    void safeZoneRadiusIsNormalized() {
        assertTrue(new ShadowCulling(-5.0f).safeZoneRadius() == 0.0f);
        assertTrue(new ShadowCulling(Float.NaN).safeZoneRadius() == 0.0f);
        assertTrue(new ShadowCulling(Float.POSITIVE_INFINITY).safeZoneRadius() == 0.0f);
        assertFalse(new ShadowCulling(0.0f).hasSafeZone());
        assertTrue(new ShadowCulling(32.0f).hasSafeZone());
    }
}
