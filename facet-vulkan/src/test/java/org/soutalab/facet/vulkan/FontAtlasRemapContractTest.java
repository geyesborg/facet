package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A remap is a page rectangle inside the atlas, frozen once and then applied to every glyph UV of
 * the page. A non-finite, zero or negative scale, or a non-finite offset, must be refused where
 * the rectangle is built instead of silently collapsing, flipping or poisoning every glyph.
 */
class FontAtlasRemapContractTest {

    @Test
    void aRealRectangleRemapsAsBefore() {
        FontAtlasRemap remap = new FontAtlasRemap(5, 0.5f, 0.25f, 0.25f, 0.5f);
        assertEquals(0.25f, remap.remapU(0.0f));
        assertEquals(0.75f, remap.remapU(1.0f));
        assertEquals(0.5f, remap.remapV(0.0f));
        assertEquals(0.75f, remap.remapV(1.0f));
    }

    @Test
    void aCollapsedOrFlippedScaleIsRefusedByName() {
        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.0f, 0.25f, 0.5f, 0.0f));
        assertTrue(zero.getMessage().contains("uScale"), zero.getMessage());
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.25f, -0.5f, 0.0f));
        assertTrue(negative.getMessage().contains("vScale"), negative.getMessage());
    }

    @Test
    void aNonFiniteScaleOrOffsetIsRefusedByName() {
        IllegalArgumentException nanScale = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, Float.NaN, 0.25f, 0.5f, 0.0f));
        assertTrue(nanScale.getMessage().contains("uScale"), nanScale.getMessage());
        IllegalArgumentException infiniteOffset = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, 0.25f, 0.5f, Float.POSITIVE_INFINITY));
        assertTrue(infiniteOffset.getMessage().contains("vOffset"), infiniteOffset.getMessage());
        IllegalArgumentException nanOffset = assertThrows(IllegalArgumentException.class,
                () -> new FontAtlasRemap(5, 0.5f, Float.NaN, 0.5f, 0.0f));
        assertTrue(nanOffset.getMessage().contains("uOffset"), nanOffset.getMessage());
    }

    @Test
    void aNonPositiveAtlasNameStaysConstructibleForTheRegistryRefusal() {
        // FontAtlasRegistry.register refuses these by storing nothing; its
        // contract tests construct them, so the freeze must not refuse first.
        assertEquals(0, new FontAtlasRemap(0, 0.5f, 0.25f, 0.5f, 0.0f).atlasTexture);
        assertEquals(-1, new FontAtlasRemap(-1, 0.5f, 0.25f, 0.5f, 0.0f).atlasTexture);
    }
}
