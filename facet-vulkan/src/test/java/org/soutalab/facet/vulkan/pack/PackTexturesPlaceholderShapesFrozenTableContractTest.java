package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.TextureType;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code PackTextures.ALL_PLACEHOLDER_SHAPES} is the prewarm table: every
 * shape {@code placeholderShape(String)} can return must be in it, or a
 * binding that resolves to nothing would create its placeholder with a
 * synchronous upload during frame recording instead of at activation.
 * As a bare array any holder could replace, duplicate or drop a shape;
 * frozen as a {@code List.of} table it keeps the same nine shapes in the
 * same order and refuses writes.
 */
class PackTexturesPlaceholderShapesFrozenTableContractTest {

    @Test
    void placeholderShapesKeepNineDistinctShapesInOrder() {
        List<PackTextures.PlaceholderShape> shapes = PackTextures.ALL_PLACEHOLDER_SHAPES;
        assertEquals(9, shapes.size(), "3 dimensionalities x 3 component classes");
        assertEquals(9, new HashSet<>(shapes).size(),
                "a duplicated shape would leave another shape unprewarmed");
        assertEquals(List.of(
                TextureType.TEXTURE_1D, TextureType.TEXTURE_1D, TextureType.TEXTURE_1D,
                TextureType.TEXTURE_2D, TextureType.TEXTURE_2D, TextureType.TEXTURE_2D,
                TextureType.TEXTURE_3D, TextureType.TEXTURE_3D, TextureType.TEXTURE_3D),
                shapes.stream().map(PackTextures.PlaceholderShape::type).toList());
        for (String spelling : new String[]{
                "sampler1D", "sampler2D", "sampler3D",
                "isampler1D", "isampler2D", "isampler3D",
                "usampler1D", "usampler2D", "usampler3D"}) {
            assertTrue(shapes.contains(PackTextures.placeholderShape(spelling)),
                    spelling + " must resolve to a prewarmed shape");
        }
    }

    @Test
    void placeholderShapesRefuseWrites() {
        List<PackTextures.PlaceholderShape> shapes = PackTextures.ALL_PLACEHOLDER_SHAPES;
        PackTextures.PlaceholderShape first = shapes.get(0);
        assertThrows(UnsupportedOperationException.class, () -> shapes.add(first),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> shapes.set(0, shapes.get(1)),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> shapes.remove(0),
                "the table must not shrink through a held reference");
        assertEquals(first, shapes.get(0), "a refused write must leave the shapes intact");
        assertEquals(9, shapes.size(), "a refused write must leave the count intact");
    }
}
