package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A remap is a page rectangle inside the atlas: the producer's scale is the
 * page's share of the atlas dimension (at most 1) and its offset the
 * rectangle's origin inside the atlas ([0, 1)). A scale above 1 or an offset
 * outside that range froze unchecked and rewrote every glyph UV of the page
 * out of the atlas instead of failing where the rectangle was built.
 */
class FontAtlasRemapBoundsContractTest {

    @Test
    void producerShapedRectanglesStayLegal() {
        // Full-atlas page, origin at the corner.
        FontAtlasRemap full = new FontAtlasRemap(5, 1.0f, 0.0f, 1.0f, 0.0f);
        assertEquals(0.0f, full.remapU(0.0f));
        assertEquals(1.0f, full.remapU(1.0f));
        assertEquals(1.0f, full.remapV(1.0f));
        // Last cell of a grid: origin just inside the atlas edge.
        FontAtlasRemap last = new FontAtlasRemap(5, 0.25f, 0.75f, 0.5f, 0.5f);
        assertEquals(0.75f, last.remapU(0.0f));
        assertEquals(1.0f, last.remapU(1.0f));
        assertEquals(0.5f, last.remapV(0.0f));
        assertEquals(1.0f, last.remapV(1.0f));
    }

    @Test
    void aScaleAboveOneIsRefusedByName() {
        IllegalArgumentException u = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 1.5f, 0.0f, 0.5f, 0.0f));
        assertTrue(u.getMessage().contains("uScale"), u.getMessage());
        IllegalArgumentException v = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.0f, 2.0f, 0.0f));
        assertTrue(v.getMessage().contains("vScale"), v.getMessage());
    }

    @Test
    void anOffsetOutsideTheAtlasIsRefusedByName() {
        IllegalArgumentException negativeU = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, -0.25f, 0.5f, 0.0f));
        assertTrue(negativeU.getMessage().contains("uOffset"), negativeU.getMessage());
        IllegalArgumentException edgeV = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.0f, 0.5f, 1.0f));
        assertTrue(edgeV.getMessage().contains("vOffset"), edgeV.getMessage());
        IllegalArgumentException pastU = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 1.25f, 0.5f, 0.0f));
        assertTrue(pastU.getMessage().contains("uOffset"), pastU.getMessage());
        IllegalArgumentException negativeV = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.0f, 0.5f, -1.0f));
        assertTrue(negativeV.getMessage().contains("vOffset"), negativeV.getMessage());
    }
}
