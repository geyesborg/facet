package org.soutalab.facet.glcompat.gtnh.client.renderer.cel.api.util;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The three-float pack documents a fully opaque alpha, but it delegated to
 * the four-float overload with COMPONENT_MASK (255) as the alpha. That
 * overload reads alpha as a normalized float, so 255 went through
 * normalizedFloatToByte and wrapped to an alpha byte of 1 - a nearly
 * transparent colour where the caller asked for opaque. Opaque in the
 * normalized form is 1.0f.
 */
class ColorABGROpaqueAlphaContractTest {

    @Test
    void threeFloatPackIsFullyOpaque() {
        assertEquals(255, ColorABGR.unpackAlpha(ColorABGR.pack(1.0f, 0.0f, 0.0f)));
        assertEquals(255, ColorABGR.unpackAlpha(ColorABGR.pack(0.25f, 0.5f, 0.75f)));
    }

    @Test
    void threeFloatPackMatchesExplicitOpaqueAlpha() {
        assertEquals(ColorABGR.pack(0.25f, 0.5f, 0.75f, 1.0f),
                ColorABGR.pack(0.25f, 0.5f, 0.75f));
    }

    @Test
    void colourChannelsStillPackAsBefore() {
        int packed = ColorABGR.pack(1.0f, 0.0f, 0.5f);
        assertEquals(255, ColorABGR.unpackRed(packed));
        assertEquals(0, ColorABGR.unpackGreen(packed));
        assertEquals(127, ColorABGR.unpackBlue(packed));
    }

    @Test
    void explicitAlphaStillPacksAsBefore() {
        assertEquals(127, ColorABGR.unpackAlpha(ColorABGR.pack(0.0f, 0.0f, 0.0f, 0.5f)));
        assertEquals(0, ColorABGR.unpackAlpha(ColorABGR.pack(0.0f, 0.0f, 0.0f, 0.0f)));
    }
}
