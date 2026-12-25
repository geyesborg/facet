package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Contract for the shared declarator-head and size-define patterns in
 * {@link PackSpirvCompiler}: hoisting the three constant patterns out of
 * {@code parseDeclarators} / {@code scanSizeDefines} must not change which
 * declarators land or which symbolic array sizes resolve, including the
 * const-int-over-define overwrite order.
 */
class PackSpirvCompilerDeclaratorPatternContractTest {

    @Test
    void symbolicAndLiteralSizesResolve() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "#define COUNT 4\n"
                        + "const int OTHER = 3;\n"
                        + "uniform float a[COUNT], b[OTHER], c[2], d;\n");
        assertEquals(List.of("a", "b", "c", "d"),
                uniforms.stream().map(PackSpirvCompiler.LooseUniform::name).toList());
        assertEquals(List.of(4, 3, 2, 0),
                uniforms.stream().map(PackSpirvCompiler.LooseUniform::arrayLength).toList());
    }

    @Test
    void constIntOverridesDefineAndUnresolvedSizeIsSkipped() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "#define N 4\n"
                        + "const int N = 7;\n"
                        + "uniform vec3 v[N];\n"
                        + "uniform float x[MISSING], y;\n");
        assertEquals(List.of("v", "y"),
                uniforms.stream().map(PackSpirvCompiler.LooseUniform::name).toList());
        assertEquals(List.of(7, 0),
                uniforms.stream().map(PackSpirvCompiler.LooseUniform::arrayLength).toList());
    }

    @Test
    void declaratorHeadsParseAndMalformedHeadsDrop() {
        List<PackSpirvCompiler.Declarator> declarators =
                PackSpirvCompiler.parseDeclarators("a = 1.5, b[COUNT], c [ 2 ], d e, f");
        assertEquals(List.of("a", "b", "c", "f"),
                declarators.stream().map(PackSpirvCompiler.Declarator::name).toList());
        assertEquals("1.5", declarators.get(0).initializer());
        assertNull(declarators.get(0).sizeToken());
        assertEquals("COUNT", declarators.get(1).sizeToken());
        assertEquals("2", declarators.get(2).sizeToken());
    }
}
