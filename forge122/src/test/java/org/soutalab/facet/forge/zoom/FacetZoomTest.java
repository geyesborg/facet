package org.soutalab.facet.forge.zoom;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.FacetConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract and state-machine tests for built-in OptiFine-style FOV zoom (R-92).
 * Structural pin per AGENTS.md: the mixin call-order seat (zoom applied before
 * the derived projection inside EntityRendererMixin) cannot execute without a
 * live game frame, so that one assertion stays source-form; everything else
 * here executes the zoom state machine and controller directly.
 */
class FacetZoomTest {

    @Test
    void theWheelIsLeftAloneWhenAScreenIsOpenEvenIfZoomLooksActive() {
        // The "actively zooming" flag only decays through the per-frame FOV call, which does not
        // run behind the pause or options menu, so it can be stale there.
        assertFalse(FacetZoom.scrollAdjustsZoom(true, true, 1), "pause/options menu: not consumed");
        assertFalse(FacetZoom.scrollAdjustsZoom(true, true, -1));
        assertTrue(FacetZoom.scrollAdjustsZoom(true, false, 1), "in game while zooming: consumed");
        assertTrue(FacetZoom.scrollAdjustsZoom(true, false, -120));
        assertFalse(FacetZoom.scrollAdjustsZoom(false, false, 1), "not zooming: never consumed");
        assertFalse(FacetZoom.scrollAdjustsZoom(true, false, 0), "no wheel movement");
    }

    @Test
    void defaultsAreOffAndUnboundSoGameplayIsUntouched() {
        FacetConfig config = new FacetConfig();
        assertFalse(config.zoom.enabled, "zoom must default to OFF");
        assertEquals(0, FacetZoom.DEFAULT_KEY_CODE, "zoom keybind must default to unbound (KEY_NONE=0)");
        assertEquals(4.0f, config.zoom.zoomFactor, 1e-6f);
        assertTrue(config.zoom.smoothZoom);
        assertFalse(config.zoom.cinematicCamera);
    }

    @Test
    void disabledOrUnboundNeverModifiesFovOrSensitivity() {
        FacetZoomState state = new FacetZoomState();
        // Disabled even with key bound and held
        assertEquals(1.0f, state.update(false, true, true, false, true, 4.0f, false, 0.016f), 1e-6f);
        assertEquals(70.0f, state.applyFov(70.0f, true), 1e-6f);
        assertEquals(1.0f, state.sensitivityMultiplier(), 1e-6f);
        assertFalse(state.isActivelyZooming());

        // Enabled but key unbound
        assertEquals(1.0f, state.update(true, false, true, false, true, 4.0f, false, 0.016f), 1e-6f);
        assertEquals(70.0f, state.applyFov(70.0f, true), 1e-6f);
        assertEquals(1.0f, state.sensitivityMultiplier(), 1e-6f);
    }

    @Test
    void activeZoomDividesWorldFovButNeverTouchesHandPass() {
        FacetZoomState state = new FacetZoomState();
        assertEquals(4.0f, state.update(true, true, true, false, true, 4.0f, false, 0.016f), 1e-6f);
        assertTrue(state.isActivelyZooming());
        assertEquals(17.5f, state.applyFov(70.0f, true), 1e-4f);
        // NEON-FEATURE-TRIO-RULING §3.2: useFovSetting == false is the first-person hand pass.
        assertEquals(70.0f, state.applyFov(70.0f, false), 1e-6f);
        assertEquals(0.25f, state.sensitivityMultiplier(), 1e-6f);
    }

    @Test
    void openingScreenOrLosingFocusReleasesZoomImmediately() {
        FacetZoomState state = new FacetZoomState();
        state.update(true, true, true, false, true, 4.0f, false, 0.016f);
        assertEquals(4.0f, state.currentZoom(), 1e-6f);

        state.update(true, true, true, true, true, 4.0f, false, 0.016f);
        assertFalse(state.isActivelyZooming());
        assertEquals(1.0f, state.currentZoom(), 1e-6f);

        state.update(true, true, true, false, true, 4.0f, false, 0.016f);
        assertEquals(4.0f, state.currentZoom(), 1e-6f);

        state.update(true, true, true, false, false, 4.0f, false, 0.016f);
        assertFalse(state.isActivelyZooming());
        assertEquals(1.0f, state.currentZoom(), 1e-6f);
    }

    @Test
    void smoothZoomInterpolatesMonotonicallyAndClampsLargeDt() {
        FacetZoomState state = new FacetZoomState();
        float afterOneStep = state.update(true, true, true, false, true, 4.0f, true, 0.016f);
        assertTrue(afterOneStep > 1.0f && afterOneStep < 4.0f, "smooth zoom must interpolate, got " + afterOneStep);

        // Huge stall dt (10s) must clamp to MAX_DT_SECONDS and remain finite in [1, 16].
        float afterStall = state.update(true, true, true, false, true, 4.0f, true, 10.0f);
        assertTrue(Float.isFinite(afterStall) && afterStall <= 4.0f && afterStall > afterOneStep);

        // NaN dt must not poison state.
        float afterNan = state.update(true, true, true, false, true, 4.0f, true, Float.NaN);
        assertTrue(Float.isFinite(afterNan));
    }

    @Test
    void factorClampingEnforcesValidRange() {
        assertEquals(FacetZoomState.DEFAULT_ZOOM_FACTOR, FacetZoomState.clampFactor(Float.NaN), 1e-6f);
        assertEquals(FacetZoomState.MIN_ZOOM_FACTOR, FacetZoomState.clampFactor(0.2f), 1e-6f);
        assertEquals(FacetZoomState.MAX_ZOOM_FACTOR, FacetZoomState.clampFactor(99.0f), 1e-6f);
    }

    @Test
    void scrollZoomAdjustsAndClampsFactor() {
        float zoomedIn = FacetZoomState.scrollZoom(4.0f, 120);
        assertEquals(5.0f, zoomedIn, 1e-5f);
        float zoomedOut = FacetZoomState.scrollZoom(5.0f, -120);
        assertEquals(4.0f, zoomedOut, 1e-5f);
        assertEquals(FacetZoomState.MAX_ZOOM_FACTOR, FacetZoomState.scrollZoom(16.0f, 120), 1e-5f);
        assertEquals(FacetZoomState.MIN_ZOOM_FACTOR, FacetZoomState.scrollZoom(1.0f, -120), 1e-5f);
    }

    @Test
    void controllerEntryPointIsIdentityForHandPassAndByDefault() {
        // Hand pass never zooms, whatever the config state.
        assertEquals(70.0f, FacetZoom.applyZoomFov(70.0f, false), 1e-6f);
        // No zoom is reported active by default. (The world-pass entry point
        // itself touches Display/config and cannot run in this offline suite;
        // its disabled/unbound identity is covered through the state machine.)
        assertFalse(FacetZoom.isActivelyZooming());
        assertEquals("key.facet.zoom", FacetZoom.KEY_DESCRIPTION);
        assertEquals("key.categories.misc", FacetZoom.KEY_CATEGORY);
    }

    @Test
    void resetAndSmoothReleaseReturnToNeutral() {
        FacetZoomState state = new FacetZoomState();
        state.update(true, true, true, false, true, 4.0f, false, 0.016f);
        state.reset();
        assertEquals(1.0f, state.currentZoom(), 1e-6f);
        assertFalse(state.isActivelyZooming());
        assertEquals(70.0f, state.applyFov(70.0f, true), 1e-6f);

        // Smooth release decays monotonically back toward 1 without undershooting.
        state.update(true, true, true, false, true, 4.0f, false, 0.016f);
        float previous = state.currentZoom();
        for (int i = 0; i < 60; i++) {
            float next = state.update(true, true, false, false, true, 4.0f, true, 0.016f);
            assertTrue(next <= previous && next >= 1.0f, "release step " + i + ": " + next);
            previous = next;
        }
        assertEquals(1.0f, previous, 1e-3f);
    }

    @Test
    void scrollAndClampEdgeCasesStayFiniteAndInRange() {
        assertEquals(4.0f, FacetZoomState.scrollZoom(4.0f, 0), 1e-6f);
        assertEquals(FacetZoomState.DEFAULT_ZOOM_FACTOR,
                FacetZoomState.scrollZoom(Float.NaN, 0), 1e-6f);
        // Non-finite factors fall back to the default, never to an extreme.
        assertEquals(FacetZoomState.DEFAULT_ZOOM_FACTOR,
                FacetZoomState.clampFactor(Float.POSITIVE_INFINITY), 1e-6f);
        assertEquals(FacetZoomState.DEFAULT_ZOOM_FACTOR,
                FacetZoomState.clampFactor(Float.NEGATIVE_INFINITY), 1e-6f);
        // A full scroll round trip returns to the starting factor.
        assertEquals(4.0f, FacetZoomState.scrollZoom(FacetZoomState.scrollZoom(4.0f, 120), -120), 1e-5f);
    }

    @Test
    void applyFovNeverDropsBelowOneDegree() {
        FacetZoomState state = new FacetZoomState();
        state.update(true, true, true, false, true, 16.0f, false, 0.016f);
        assertEquals(1.0f, state.applyFov(8.0f, true), 1e-6f);
        assertEquals(10.0f, state.applyFov(160.0f, true), 1e-4f);
        assertEquals(1.0f / 16.0f, state.sensitivityMultiplier(), 1e-6f);
    }

    @Test
    void entityRendererMixinAppliesZoomBeforeDerivedProjection() throws Exception {
        Path mixin = Path.of("src/main/java/org/soutalab/facet/forge/mixin/core/EntityRendererMixin.java");
        String source = Files.readString(mixin, StandardCharsets.UTF_8);
        int zoomCall = source.indexOf("FacetZoom.applyZoomFov");
        int projCall = source.indexOf("backend.applyDerivedProjection(fov,");
        assertTrue(zoomCall > 0, "EntityRendererMixin must invoke FacetZoom.applyZoomFov");
        assertTrue(projCall > zoomCall,
                "zoom FOV must be applied strictly before backend.applyDerivedProjection so culling and pack uniforms agree");
    }

    @Test
    void sensitivityOverrideRestoresBaseWhenFieldUntouched() {
        FacetZoomState.SensitivityOverride override = new FacetZoomState.SensitivityOverride();
        float field = override.apply(0.5f, 0.25f);
        assertEquals(0.125f, field, 1e-6f);
        assertTrue(override.isActive());
        // Multiplier moves as zoom decays; base stays the pre-zoom value.
        field = override.apply(field, 0.5f);
        assertEquals(0.25f, field, 1e-6f);
        assertEquals(0.5f, override.release(field), 1e-6f);
        assertFalse(override.isActive());
    }

    @Test
    void sensitivityOverrideAdoptsInterveningChangeInsteadOfClobberingIt() {
        FacetZoomState.SensitivityOverride override = new FacetZoomState.SensitivityOverride();
        float field = override.apply(0.5f, 0.25f);
        // Another mod / command sets a new sensitivity while zoom is held:
        // it becomes the base and is scaled from there, not overwritten.
        field = override.apply(0.8f, 0.25f);
        assertEquals(0.2f, field, 1e-6f);
        assertEquals(0.8f, override.release(field), 1e-6f);

        // Intervening change followed by release with no frame in between
        // (non-smooth zoom, options edit at the title screen): kept as-is.
        FacetZoomState.SensitivityOverride second = new FacetZoomState.SensitivityOverride();
        second.apply(0.5f, 0.25f);
        assertEquals(0.8f, second.release(0.8f), 1e-6f);
        assertFalse(second.isActive());
        // Release when never engaged leaves the field alone.
        assertEquals(0.8f, second.release(0.8f), 1e-6f);
    }

    @Test
    void smoothCameraOverrideAdoptsInterveningToggle() {
        // Pre-zoom off, zoom forces on, release restores off.
        FacetZoomState.SmoothCameraOverride override = new FacetZoomState.SmoothCameraOverride();
        boolean field = override.apply(false);
        assertTrue(field);
        assertFalse(override.release(field));

        // User toggles smooth camera off with its keybind while zoom holds
        // it on: adopted as the base, still forced while held, off after.
        FacetZoomState.SmoothCameraOverride toggled = new FacetZoomState.SmoothCameraOverride();
        field = toggled.apply(true);
        assertTrue(field);
        field = toggled.apply(false);
        assertTrue(field, "zoom still forces smooth camera while held");
        assertFalse(toggled.release(field), "intervening toggle must survive release");

        // Intervening toggle with no frame before release is kept as-is.
        FacetZoomState.SmoothCameraOverride direct = new FacetZoomState.SmoothCameraOverride();
        direct.apply(false);
        assertFalse(direct.release(false));
        assertFalse(direct.isActive());
    }
}
