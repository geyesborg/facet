package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link CemBox} and {@link CemSprite} already refuse non-finite geometry, and
 * the parser refuses non-finite JSON numbers and non-positive texture sizes,
 * but {@link CemPart} froze its own transform unchecked: a directly built part
 * could carry an infinite translate/rotate/scale/offset, a zero or negative
 * texture extent, or a submodel whose parent slot names a different part.
 */
class CemPartFiniteTransformContractTest {

    private static CemPart part(float translateX, float rotateY, float scale, float offsetZ,
            int textureWidth, int textureHeight, List<CemPart> submodels) {
        return new CemPart(2, 0, "part",
                translateX, 0f, 0f, 0f, rotateY, 0f, scale, 0f, 0f, offsetZ,
                textureWidth, textureHeight, false, false, "", null,
                List.of(), List.of(), submodels);
    }

    private static CemPart ordinary(List<CemPart> submodels) {
        return part(1f, 0.5f, 1f, 0f, 64, 32, submodels);
    }

    @Test
    void nonFiniteTransformFieldsAreRefused() {
        IllegalArgumentException translate = assertThrows(IllegalArgumentException.class,
                () -> part(Float.POSITIVE_INFINITY, 0f, 1f, 0f, 64, 32, List.of()));
        assertTrue(translate.getMessage().contains("translateX"), translate.getMessage());
        IllegalArgumentException rotate = assertThrows(IllegalArgumentException.class,
                () -> part(0f, Float.NaN, 1f, 0f, 64, 32, List.of()));
        assertTrue(rotate.getMessage().contains("rotateY"), rotate.getMessage());
        IllegalArgumentException scale = assertThrows(IllegalArgumentException.class,
                () -> part(0f, 0f, Float.NEGATIVE_INFINITY, 0f, 64, 32, List.of()));
        assertTrue(scale.getMessage().contains("scale"), scale.getMessage());
        IllegalArgumentException offset = assertThrows(IllegalArgumentException.class,
                () -> part(0f, 0f, 1f, Float.NaN, 64, 32, List.of()));
        assertTrue(offset.getMessage().contains("offsetZ"), offset.getMessage());
    }

    @Test
    void nonPositiveTextureSizeIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> part(0f, 0f, 1f, 0f, 0, 32, List.of()));
        IllegalArgumentException height = assertThrows(IllegalArgumentException.class,
                () -> part(0f, 0f, 1f, 0f, 64, -1, List.of()));
        assertTrue(height.getMessage().contains("texture"), height.getMessage());
    }

    @Test
    void submodelParentedToAnotherSlotIsRefused() {
        CemPart stray = new CemPart(3, 1, "stray",
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                List.of(), List.of(), List.of());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ordinary(List.of(stray)));
        assertTrue(e.getMessage().contains("submodel"), e.getMessage());
    }

    @Test
    void ordinaryPartWithOwnSubmodelIsAccepted() {
        CemPart child = new CemPart(3, 2, "child",
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                List.of(), List.of(), List.of());
        CemPart parent = ordinary(List.of(child));
        assertEquals(List.of(child), parent.submodels());
        assertEquals(64, parent.textureWidth());
        assertEquals(1f, parent.translateX());
    }
}
