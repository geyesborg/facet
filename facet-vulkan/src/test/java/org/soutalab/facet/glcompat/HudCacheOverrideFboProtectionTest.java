package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ruling 2026-12-07, finding 1: the HUD-cache alpha/blend override may only be in force
 * while the back-face redirect is active AND the main framebuffer is bound. A mod binding
 * its own FBO mid-redirect (Xaero's minimap framebuffer) must keep its real alpha state.
 */
class HudCacheOverrideFboProtectionTest {

    @Test
    void overrideOnlyEffectiveOnMainWhileRedirectActive() {
        assertTrue(GLSMBlend.hudCacheOverrideEffective(true, true));
        assertFalse(GLSMBlend.hudCacheOverrideEffective(true, false),
                "non-main FBO bind must suspend the override");
        assertFalse(GLSMBlend.hudCacheOverrideEffective(false, true));
        assertFalse(GLSMBlend.hudCacheOverrideEffective(false, false));
    }
}
