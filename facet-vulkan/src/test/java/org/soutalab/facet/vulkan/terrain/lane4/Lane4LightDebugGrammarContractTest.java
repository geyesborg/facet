package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The lane4 light debug view ({@code facet.debug.lane4LightDebug}) resolves
 * through the tree's numeric grammar: surrounding ASCII whitespace is
 * ignored, so a padded value selects the view asked for instead of
 * {@code Integer.getInteger} silently resolving it to 0 and falling through
 * to the probes token / normal view. Drives the raw-property production seam
 * {@code lightDebugMode()} uses, plus that entry point itself.
 */
class Lane4LightDebugGrammarContractTest {

    @Test
    void asciiPaddedValueSelectsTheView() {
        assertEquals(2, Lane4LodFrontend.lightDebugDirectFromProperty(" 2 "));
        assertEquals(1, Lane4LodFrontend.lightDebugDirectFromProperty("\t1\r\n"));
        assertEquals(3, Lane4LodFrontend.lightDebugDirectFromProperty(" 3"));
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        assertEquals(2, Lane4LodFrontend.lightDebugDirectFromProperty("2"));
        assertEquals(2, Lane4LodFrontend.lightDebugDirectFromProperty("0x2"));
        assertEquals(2, Lane4LodFrontend.lightDebugDirectFromProperty("02"));
        assertEquals(3, Lane4LodFrontend.lightDebugDirectFromProperty("#3"));
        assertEquals(2, Lane4LodFrontend.lightDebugDirectFromProperty("+2"));
    }

    @Test
    void unsetAndUnrecognisedStayZeroForTheProbesFallback() {
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty(null));
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty("garbage"));
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty(""));
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty(" 0 "));
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty("99999999999999999999"));
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty("\u20032"));
        assertEquals(0, Lane4LodFrontend.lightDebugDirectFromProperty("2\u001c"));
    }

    @Test
    void paddedDirectValueWinsOverProbesAndClampsLikeCanonical() {
        String prevDirect = System.getProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY);
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    Lane4LodFrontend.LIGHT_DEBUG_PROPERTY + "=1");
            System.setProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, " 2 ");
            assertEquals(2, Lane4LodFrontend.lightDebugMode(),
                    "padded direct property wins over the probes token");

            System.setProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, " 9 ");
            assertEquals(0, Lane4LodFrontend.lightDebugMode(),
                    "padded out-of-range clamps to normal, like canonical 9");

            System.setProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, "garbage");
            assertEquals(1, Lane4LodFrontend.lightDebugMode(),
                    "unrecognised direct value still falls back to the probes token");
        } finally {
            restoreProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, prevDirect);
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
