package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract for {@code CompatShaderTransformer.SHADOW_RENAMES}: the
 * shadow-sampler rename table is frozen like its neighbours
 * ({@code COMPAT_BUILTINS} as {@code Set.of}, {@code MATRIX_RENAMES} as
 * {@code Map.of}), so no holder of the reference can rename a legacy
 * shadow entry point onto a different core function or reorder the
 * pairs. Order is part of the contract: {@code shadow2D} is applied
 * before {@code shadow2DProj}, so the table stays an ordered list of
 * pairs rather than a map.
 */
class CompatShaderTransformerShadowRenamesFrozenTableContractTest {

    @Test
    void tableCarriesTheSixShadowPairsInOrder() throws Exception {
        assertEquals(List.of(
                List.of("shadow2D", "texture"),
                List.of("shadow2DLod", "textureLod"),
                List.of("shadow1D", "texture"),
                List.of("shadow1DProj", "textureProj"),
                List.of("shadow2DProj", "textureProj"),
                List.of("shadow1DLod", "textureLod")), shadowRenames());
    }

    @Test
    void tableAndPairsRefuseMutation() throws Exception {
        List<List<String>> table = shadowRenames();
        assertThrows(UnsupportedOperationException.class,
                () -> table.add(List.of("shadow2DRect", "texture")));
        assertThrows(UnsupportedOperationException.class,
                () -> table.set(0, List.of("shadow2D", "textureProj")));
        assertThrows(UnsupportedOperationException.class, () -> table.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> table.get(0).set(1, "textureProj"));
        assertThrows(UnsupportedOperationException.class,
                () -> table.get(0).add("textureProj"));
    }

    @SuppressWarnings("unchecked")
    private static List<List<String>> shadowRenames() throws Exception {
        Field field = CompatShaderTransformer.class.getDeclaredField("SHADOW_RENAMES");
        field.setAccessible(true);
        return (List<List<String>>) field.get(null);
    }
}
