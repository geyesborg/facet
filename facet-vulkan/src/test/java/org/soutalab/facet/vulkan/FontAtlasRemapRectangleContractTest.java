package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A remap is a page rectangle inside the atlas. Each field can sit inside
 * its own range while the rectangle still hangs past the atlas edge (an
 * origin at 0.75 with a scale of 0.5), rewriting the page's far glyphs to
 * UVs above 1 instead of failing where the rectangle was built.
 */
class FontAtlasRemapRectangleContractTest {

    @Test
    void aRectangleHangingPastTheAtlasEdgeIsRefusedByName() {
        IllegalArgumentException u = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.75f, 0.5f, 0.0f));
        assertTrue(u.getMessage().contains("uOffset + uScale"), u.getMessage());
        IllegalArgumentException v = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.0f, 0.5f, 0.75f));
        assertTrue(v.getMessage().contains("vOffset + vScale"), v.getMessage());
        // A full-width page starting anywhere but the corner overhangs.
        assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 1.0f, 0.25f, 1.0f, 0.0f));
        assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 1.0f, 0.0f, 1.0f, 0.25f));
    }

    @Test
    void aRectangleEndingExactlyAtTheEdgeStaysLegal() {
        FontAtlasRemap last = new FontAtlasRemap(5, 0.25f, 0.75f, 0.5f, 0.5f);
        assertEquals(1.0f, last.remapU(1.0f));
        assertEquals(1.0f, last.remapV(1.0f));
        FontAtlasRemap full = new FontAtlasRemap(5, 1.0f, 0.0f, 1.0f, 0.0f);
        assertEquals(1.0f, full.remapU(1.0f));
        assertEquals(1.0f, full.remapV(1.0f));
    }

    @Test
    void producerDivisionRoundingAtTheEdgeStaysLegal() {
        // The producer divides origin and size separately; an edge page's
        // quotients can sum a couple of ulps past 1. That rounding is not
        // an overhang, but anything past it is.
        float ulp = Math.ulp(1.0f);
        new FontAtlasRemap(5, 1.0f, ulp, 1.0f, 2.0f * ulp);
        assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 1.0f, 3.0f * ulp, 1.0f, 0.0f));
        assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 1.0f, 0.0f, 1.0f, 3.0f * ulp));
    }
}
