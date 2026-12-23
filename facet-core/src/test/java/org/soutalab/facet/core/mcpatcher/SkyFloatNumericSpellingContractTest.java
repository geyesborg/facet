package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A Java-spelled sky float used to land as the plain form through
 * {@code Float.parseFloat}, so {@code speed=1.5f},
 * {@code speed=1.5d}, the hex float {@code speed=0x1.0p1},
 * {@code transition=2f} and {@code axis=0x1.0p-1 0 0} were genuine
 * values even though the grammar writes plain decimal and garbled
 * values already take the existing invalid/default handling. Those
 * spellings must now take that same handling; canonical, negative,
 * exponent, {@code .5}/{@code 5.}, signed-zero and non-finite forms
 * are unchanged.
 */
class SkyFloatNumericSpellingContractTest {

    private static SkyLayer.ParseResult g5Layer(String extra) {
        String text = "source=sky1.png\n"
                + "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n"
                + extra;
        return SkyLayer.parse(McPatcherProperties.parse(text),
                "assets/minecraft/optifine/sky/world0/sky1.properties",
                SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void javaSpelledSpeedAndTransitionUseExistingDefaults() {
        for (String spelling : new String[] {"1.5f", "1.5d", "0x1.0p1", "1.5F", "1.5D"}) {
            SkyLayer.ParseResult speed = g5Layer("speed=" + spelling + "\n");
            assertTrue(speed.isValid(), spelling);
            assertEquals(1.0f, speed.layer().speed(), spelling);
            assertFalse(speed.warnings().isEmpty(), spelling);
        }

        SkyLayer.ParseResult transition = g5Layer("transition=2f\n");
        assertTrue(transition.isValid());
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS,
                transition.layer().transitionSeconds());
        assertFalse(transition.warnings().isEmpty());

        SkyLayer.ParseResult hexTransition = g5Layer("transition=0x1.0p1\n");
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS,
                hexTransition.layer().transitionSeconds());
    }

    @Test
    void javaSpelledAxisComponentUsesDefaultAxis() {
        SkyLayer.ParseResult hex = g5Layer("axis=0x1.0p-1 0 0\n");
        assertTrue(hex.isValid());
        assertEquals(SkyLayer.DEFAULT_AXIS, hex.layer().axis());
        assertFalse(hex.warnings().isEmpty());

        SkyLayer.ParseResult suffix = g5Layer("axis=0 1f 0\n");
        assertTrue(suffix.isValid());
        assertEquals(SkyLayer.DEFAULT_AXIS, suffix.layer().axis());
    }

    @Test
    void validAndMalformedNeighbourFormsAreUnchanged() {
        assertEquals(1.5f, g5Layer("speed=1.5\n").layer().speed());
        assertEquals(0.5f, g5Layer("speed=.5\n").layer().speed());
        assertEquals(5.0f, g5Layer("speed=5.\n").layer().speed());
        assertEquals(2.0f, g5Layer("transition=2\n").layer().transitionSeconds());
        // Exponent signs are not a leading plus.
        assertEquals(1.0e30f, g5Layer("speed=1e+30\n").layer().speed());
        // Negative and non-finite handling is untouched.
        assertFalse(g5Layer("speed=-0.5\n").isValid());
        assertFalse(g5Layer("speed=NaN\n").isValid());
        assertFalse(g5Layer("speed=Infinity\n").isValid());
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS,
                g5Layer("transition=NaN\n").layer().transitionSeconds());
        assertEquals(SkyLayer.DEFAULT_AXIS,
                g5Layer("axis=NaN 0 0\n").layer().axis());
        assertEquals(1.0f, g5Layer("speed=fast\n").layer().speed());
        assertEquals(1.0f, g5Layer("speed=+1.5\n").layer().speed());
    }
}
