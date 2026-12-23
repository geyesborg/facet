package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The {@code -Dfacet.quickbench.captureMax} corpus cap in the tree's numeric-knob
 * grammar: a padded {@code " 8 "} caps the quickbench corpus at 8 sections instead of
 * silently resolving to the default 64, while unset/unrecognised values keep that
 * default. Drives the raw-property production seam {@code MAX} is initialised from.
 */
class QuickBenchCaptureMaxGrammarContractTest {

    @Test
    void canonicalAndPaddedValuesCapTheCorpus() {
        assertEquals(8, QuickBenchCapture.captureMaxFromProperty("8"));
        assertEquals(8, QuickBenchCapture.captureMaxFromProperty(" 8 "));
        assertEquals(8, QuickBenchCapture.captureMaxFromProperty("\t8\n"));
        assertEquals(0, QuickBenchCapture.captureMaxFromProperty(" 0 "));
        assertEquals(-1, QuickBenchCapture.captureMaxFromProperty(" -1 "));
        assertEquals(16, QuickBenchCapture.captureMaxFromProperty(" 0x10 "));
        assertEquals(8, QuickBenchCapture.captureMaxFromProperty("010"));
        assertEquals(64, QuickBenchCapture.captureMaxFromProperty("64"));
    }

    @Test
    void unsetAndUnrecognisedValuesKeepTheDefaultCap() {
        for (String value : new String[]{null, "", "  ", "garbage", "8x", "8.0",
                "\u00018", "8\u0001", "\u00a08\u00a0", "99999999999999999999"}) {
            assertEquals(64, QuickBenchCapture.captureMaxFromProperty(value),
                    "'" + value + "' must keep the default 64-section cap");
        }
    }
}
