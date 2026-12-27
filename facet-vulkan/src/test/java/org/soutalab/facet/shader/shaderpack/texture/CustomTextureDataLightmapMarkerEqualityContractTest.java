package org.soutalab.facet.shader.shaderpack.texture;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A lightmap marker is the one custom-texture entry with value equality:
 * every marker in the pack's texture table is the same entry, so markers
 * equal each other and share a hash. The equals contract also requires
 * answering false for null, but the marker dereferenced its argument and
 * threw instead - the only entry here that did.
 */
class CustomTextureDataLightmapMarkerEqualityContractTest {

    @Test
    void markerDoesNotEqualNull() {
        assertFalse(new CustomTextureData.LightmapMarker().equals(null));
    }

    @Test
    void markersEqualEachOtherAndShareHash() {
        CustomTextureData.LightmapMarker first = new CustomTextureData.LightmapMarker();
        CustomTextureData.LightmapMarker second = new CustomTextureData.LightmapMarker();
        assertTrue(first.equals(first));
        assertTrue(first.equals(second));
        assertTrue(second.equals(first));
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void markerDoesNotEqualOtherEntries() {
        CustomTextureData.LightmapMarker marker = new CustomTextureData.LightmapMarker();
        assertFalse(marker.equals(new CustomTextureData.ResourceData("minecraft", "lightmap")));
        assertFalse(marker.equals("lightmap"));
    }
}
