package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed sky float used to land as the plain form through
 * {@code Float.parseFloat}, so {@code speed=+1.5},
 * {@code transition=+2} and {@code axis=+1 0 0} were genuine values
 * even though the grammar writes plain decimal and garbled values
 * already take the existing invalid/default handling. A leading
 * {@code +} must now take that same handling; canonical, negative,
 * exponent, signed-zero and non-finite forms are unchanged.
 */
class SkyPlusSignedFloatContractTest {

    private static SkyLayer.ParseResult g5Layer(String extra) {
        String text = "source=sky1.png\n"
                + "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                + extra;
        return SkyLayer.parse(McPatcherProperties.parse(text),
                "assets/minecraft/optifine/sky/world0/sky1.properties",
                SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void plusSignedSpeedAndTransitionUseExistingDefaults() {
        SkyLayer.ParseResult speed = g5Layer("speed=+1.5\n");
        assertTrue(speed.isValid());
        assertEquals(1.0f, speed.layer().speed());
        assertFalse(speed.warnings().isEmpty());

        SkyLayer.ParseResult transition = g5Layer("transition=+2\n");
        assertTrue(transition.isValid());
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS,
                transition.layer().transitionSeconds());
        assertFalse(transition.warnings().isEmpty());
    }

    @Test
    void plusSignedAxisComponentUsesDefaultAxis() {
        SkyLayer.ParseResult x = g5Layer("axis=+0 0 1\n");
        assertTrue(x.isValid());
        assertEquals(SkyLayer.DEFAULT_AXIS, x.layer().axis());
        assertFalse(x.warnings().isEmpty());

        SkyLayer.ParseResult y = g5Layer("axis=0 +1 0\n");
        assertTrue(y.isValid());
        assertEquals(SkyLayer.DEFAULT_AXIS, y.layer().axis());
    }

    @Test
    void validAndMalformedNeighbourFormsAreUnchanged() {
        assertEquals(1.5f, g5Layer("speed=1.5\n").layer().speed());
        assertEquals(2.0f, g5Layer("transition=2\n").layer().transitionSeconds());
        assertEquals(0.0f, g5Layer("transition=0\n").layer().transitionSeconds());
        assertEquals(new SkyLayer.Axis(1.0f, 0.0f, 0.0f),
                g5Layer("axis=0 0 1\n").layer().axis());
        // Exponent signs are not a leading plus.
        assertEquals(1.0e30f, g5Layer("speed=1e+30\n").layer().speed());
        assertTrue(g5Layer("axis=1e30 0 0\n").isValid());
        // Negative and non-finite handling is untouched.
        assertFalse(g5Layer("speed=-0.5\n").isValid());
        assertFalse(g5Layer("speed=NaN\n").isValid());
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS,
                g5Layer("transition=NaN\n").layer().transitionSeconds());
        assertEquals(SkyLayer.DEFAULT_AXIS,
                g5Layer("axis=NaN 0 0\n").layer().axis());
        assertEquals(1.0f, g5Layer("speed=fast\n").layer().speed());
    }
}
