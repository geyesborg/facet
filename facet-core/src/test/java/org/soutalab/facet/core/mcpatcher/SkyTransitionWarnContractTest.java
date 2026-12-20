package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A G5 {@code transition=} that parses as a number but is NaN, infinite or
 * negative used to be silently replaced with the 1-second default, while
 * unparseable text warned and a bad {@code speed} rejected the layer. The
 * fallback now warns, naming the raw value; valid and absent values stay
 * warning-free, and garbled text keeps its single existing warning.
 */
class SkyTransitionWarnContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String BASE = "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer.ParseResult parse(String extra) {
        return SkyLayer.parse(McPatcherProperties.parse(BASE + extra),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void nonFiniteOrNegativeTransitionWarnsAndDefaults() {
        for (String bad : new String[] {"NaN", "Infinity", "-Infinity", "-5", "-0.5"}) {
            SkyLayer.ParseResult result = parse("transition=" + bad + "\n");
            assertTrue(result.isValid(), bad);
            assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS,
                    result.layer().transitionSeconds(), bad);
            assertEquals(1, result.warnings().size(), bad + " -> " + result.warnings());
            assertTrue(result.warnings().get(0).contains("transition")
                    && result.warnings().get(0).contains(bad), result.warnings().toString());
        }
    }

    @Test
    void validAndAbsentTransitionStayWarningFree() {
        SkyLayer.ParseResult valid = parse("transition=2.0\n");
        assertTrue(valid.isValid());
        assertEquals(2.0f, valid.layer().transitionSeconds());
        assertTrue(valid.warnings().isEmpty(), valid.warnings().toString());

        SkyLayer.ParseResult zero = parse("transition=0\n");
        assertTrue(zero.isValid());
        assertEquals(0.0f, zero.layer().transitionSeconds());
        assertTrue(zero.warnings().isEmpty(), zero.warnings().toString());

        SkyLayer.ParseResult absent = parse("");
        assertTrue(absent.isValid());
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS, absent.layer().transitionSeconds());
        assertTrue(absent.warnings().isEmpty(), absent.warnings().toString());
    }

    @Test
    void garbledTransitionWarnsOnce() {
        SkyLayer.ParseResult result = parse("transition=abc\n");
        assertTrue(result.isValid());
        assertEquals(SkyLayer.DEFAULT_TRANSITION_SECONDS, result.layer().transitionSeconds());
        assertEquals(1, result.warnings().size(), result.warnings().toString());
    }
}
