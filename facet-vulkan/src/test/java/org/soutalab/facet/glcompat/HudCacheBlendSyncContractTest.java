package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.hooks.GLSMConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #3380 (#2844 audit R3-2): the blend-off alpha forcing in {@code GLStateManager.changeColor}
 * reads {@code GLSMConfig.hudCacheBlendEnabled}, whose only writer was the blend
 * toggle seat while the override was already on. An element that inherits its blend
 * state across the redirect boundary (no enable/disable call of its own — the mod
 * HUD shape) therefore captured with whatever flag the previous window left behind:
 * inherited blend-enabled with a stale {@code false} forced translucent colour
 * alpha to 1 (opaque capture), and inherited blend-disabled with a stale
 * {@code true} skipped the forcing (straight RGB + alpha&lt;1 in the face, which the
 * premultiplied composite over-brightens). The same staleness crossed the
 * non-main-FBO suspend/resume, where toggles inside the mod FBO run with the
 * override off. Turning the override on must sync the flag from the effective
 * blend state.
 */
class HudCacheBlendSyncContractTest {

    @BeforeEach
    void resetBlendSeats() {
        restore();
    }

    @AfterEach
    void restoreBlendSeats() {
        restore();
    }

    private static void restore() {
        GLSMBlend.setHudCacheOverride(false);
        GLSMBlend.disableBlend();
        GLSMConfig.hudCacheBlendEnabled = false;
        GLStateManager.changeColor(1.0F, 1.0F, 1.0F, 1.0F);
    }

    @Test
    void inheritedBlendEnabledSyncsAtOverrideOn() {
        // Blend enabled before the capture window opens; the toggle ran with the
        // override off, so the flag still holds its initial false.
        GLSMBlend.enableBlend();
        assertFalse(GLSMConfig.hudCacheBlendEnabled, "precondition: flag stale false");

        GLSMBlend.setHudCacheOverride(true);

        assertTrue(GLSMConfig.hudCacheBlendEnabled,
                "override-on must sync the flag from the inherited blend state");
        GLStateManager.changeColor(1.0F, 1.0F, 1.0F, 0.5F);
        assertEquals(0.5F, GLStateManager.ctx().color.getAlpha(),
                "translucent colour must not be forced opaque when blend is inherited enabled");
    }

    @Test
    void inheritedBlendDisabledSyncsAtOverrideOn() {
        // A capture window that ended blend-enabled leaves the flag true; blend is
        // then disabled outside the window, again with the override off.
        GLSMBlend.setHudCacheOverride(true);
        GLSMBlend.enableBlend();
        GLSMBlend.setHudCacheOverride(false);
        GLSMBlend.disableBlend();
        assertTrue(GLSMConfig.hudCacheBlendEnabled, "precondition: flag stale true");

        GLSMBlend.setHudCacheOverride(true);

        assertFalse(GLSMConfig.hudCacheBlendEnabled,
                "override-on must sync the flag from the inherited blend state");
        GLStateManager.changeColor(1.0F, 1.0F, 1.0F, 0.5F);
        assertEquals(1.0F, GLStateManager.ctx().color.getAlpha(),
                "blend-off replace colour alpha must be forced to 1 for the face");
    }

    @Test
    void fboResumeResyncsAfterTogglesInsideModFbo() {
        // Capture running blend-disabled; a mod binds its own FBO (override
        // suspended), enables blend for its internal draws, then the main target
        // resumes the capture with blend still enabled.
        GLSMBlend.setHudCacheOverride(true);
        assertFalse(GLSMConfig.hudCacheBlendEnabled);
        GLSMBlend.setHudCacheOverride(false);
        GLSMBlend.enableBlend();

        GLSMBlend.setHudCacheOverride(true);

        assertTrue(GLSMConfig.hudCacheBlendEnabled,
                "FBO resume must resync the flag, not reuse the pre-suspend value");
    }

    @Test
    void togglesInsideCaptureStillUpdateFlag() {
        GLSMBlend.setHudCacheOverride(true);
        GLSMBlend.enableBlend();
        assertTrue(GLSMConfig.hudCacheBlendEnabled);
        GLSMBlend.disableBlend();
        assertFalse(GLSMConfig.hudCacheBlendEnabled);
    }
}
