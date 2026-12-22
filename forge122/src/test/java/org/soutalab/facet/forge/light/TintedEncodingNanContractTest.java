package org.soutalab.facet.forge.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tinted coloured-light encoding contract: a NaN red or radius from the
 * supplying mod must not encode as NaN. A NaN red is not a tinted marker at
 * all (the grid drops the whole source for one bad channel), and a NaN
 * radius is a level-0 source, not a NaN level.
 */
final class TintedEncodingNanContractTest {

    @Test
    void nanRedEncodesAsZeroRedTintedMarker() {
        float encoded = DynamicLightPolicy.encodeTintedRed(Float.NaN);
        assertTrue(DynamicLightPolicy.isTintedRed(encoded),
                "the encoded red must still read as a tinted marker");
        assertEquals(-2.0f, encoded, 0.0f, "a NaN red reads as 0, like a negative one");
    }

    @Test
    void nanRadiusIsLevelZero() {
        assertEquals(0.0f, DynamicLightPolicy.tintedLevel(Float.NaN), 0.0f);
    }

    @Test
    void finiteValuesEncodeAsBefore() {
        assertEquals(-2.5f, DynamicLightPolicy.encodeTintedRed(0.5f), 0.0f);
        assertEquals(-3.0f, DynamicLightPolicy.encodeTintedRed(2.0f), 0.0f);
        assertEquals(15.0f, DynamicLightPolicy.tintedLevel(99.0f), 0.0f);
        assertEquals(7.0f, DynamicLightPolicy.tintedLevel(7.0f), 0.0f);
    }
}
