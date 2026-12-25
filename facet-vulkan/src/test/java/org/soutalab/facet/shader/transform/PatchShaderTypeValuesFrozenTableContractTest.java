package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.ShaderType;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link PatchShaderType#VALUES} is the stage table
 * {@code ShaderTransformer.transformInternal} iterates to visit the stages a
 * pack supplied, in declaration order. As a public array any holder could
 * rewrite an entry and silently reorder or drop a stage for every later
 * transform; frozen as a {@code List.of} table it keeps the same iteration
 * order and refuses writes.
 */
class PatchShaderTypeValuesFrozenTableContractTest {

    @Test
    void valuesKeepDeclarationOrder() {
        assertEquals(Arrays.asList(PatchShaderType.values()), PatchShaderType.VALUES);
        assertEquals(
                List.of(PatchShaderType.VERTEX, PatchShaderType.GEOMETRY,
                        PatchShaderType.TESS_CONTROL, PatchShaderType.TESS_EVAL,
                        PatchShaderType.FRAGMENT, PatchShaderType.COMPUTE),
                PatchShaderType.VALUES);
    }

    @Test
    void valuesRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> PatchShaderType.VALUES.set(0, PatchShaderType.COMPUTE));
        assertThrows(UnsupportedOperationException.class,
                () -> PatchShaderType.VALUES.add(PatchShaderType.VERTEX));
        assertThrows(UnsupportedOperationException.class,
                () -> PatchShaderType.VALUES.remove(0));
        assertEquals(PatchShaderType.VERTEX, PatchShaderType.VALUES.get(0));
    }

    @Test
    void eachStageKeepsItsGlShaderTypeAndRoundTrips() {
        ShaderType[] expected = {
                ShaderType.VERTEX, ShaderType.GEOMETRY, ShaderType.TESSELATION_CONTROL,
                ShaderType.TESSELATION_EVAL, ShaderType.FRAGMENT, ShaderType.COMPUTE};
        assertEquals(expected.length, PatchShaderType.VALUES.size());
        for (int i = 0; i < expected.length; i++) {
            PatchShaderType stage = PatchShaderType.VALUES.get(i);
            assertSame(expected[i], stage.glShaderType);
            PatchShaderType[] back = PatchShaderType.fromGlShaderType(stage.glShaderType);
            assertEquals(1, back.length);
            assertSame(stage, back[0]);
        }
    }
}
