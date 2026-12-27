package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for deferring the symbolic-size define scans in
 * {@link PackSpirvCompiler#scanLooseUniforms}: the {@code #define} /
 * {@code const int} map is now collected on the first declarator whose
 * array size is a name instead of up front, so scalar and numeric-sized
 * sources skip both whole-source scans. Resolution must be unchanged,
 * including a define spelled after the uniform that uses it (the map is
 * still collected from the whole cleaned source) and the
 * const-int-over-define overwrite order.
 */
class PackSpirvCompilerLazySizeDefinesContractTest {

    private static List<String> names(List<PackSpirvCompiler.LooseUniform> uniforms) {
        return uniforms.stream().map(PackSpirvCompiler.LooseUniform::name).toList();
    }

    private static List<Integer> lengths(List<PackSpirvCompiler.LooseUniform> uniforms) {
        return uniforms.stream().map(PackSpirvCompiler.LooseUniform::arrayLength).toList();
    }

    @Test
    void scalarAndNumericSizesNeedNoDefines() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "#define COUNT 4\n"
                        + "const int OTHER = 3;\n"
                        + "uniform float a, b[2], c;\n"
                        + "uniform vec3 v[12];\n");
        assertEquals(List.of("a", "b", "c", "v"), names(uniforms));
        assertEquals(List.of(0, 2, 0, 12), lengths(uniforms));
    }

    @Test
    void symbolicSizeAfterNumericOnesStillResolves() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "#define COUNT 4\n"
                        + "uniform float a, b[2], c[COUNT], d;\n");
        assertEquals(List.of("a", "b", "c", "d"), names(uniforms));
        assertEquals(List.of(0, 2, 4, 0), lengths(uniforms));
    }

    @Test
    void defineAfterTheUniformStillResolves() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "uniform float a[COUNT];\n"
                        + "#define COUNT 5\n");
        assertEquals(List.of("a"), names(uniforms));
        assertEquals(List.of(5), lengths(uniforms));
    }

    @Test
    void unresolvedSymbolicSizeSkipsAndLaterOnesResolve() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "#define N 4\n"
                        + "const int N = 7;\n"
                        + "uniform float x[MISSING], y[N], z;\n");
        assertEquals(List.of("y", "z"), names(uniforms));
        assertEquals(List.of(7, 0), lengths(uniforms));
    }

    @Test
    void commentedOutDefineDoesNotResolve() {
        List<PackSpirvCompiler.LooseUniform> uniforms = PackSpirvCompiler.scanLooseUniforms(
                "// #define COUNT 4\n"
                        + "/* const int OTHER = 3; */\n"
                        + "uniform float a[COUNT], b[OTHER], c;\n");
        assertEquals(List.of("c"), names(uniforms));
        assertEquals(List.of(0), lengths(uniforms));
    }

    @Test
    void noLooseUniformsHarvestsNothing() {
        assertEquals(List.of(), PackSpirvCompiler.scanLooseUniforms(
                "#define COUNT 4\nuniform sampler2D tex;\n"));
        assertEquals(List.of(), PackSpirvCompiler.scanLooseUniforms(""));
        assertEquals(List.of(), PackSpirvCompiler.scanLooseUniforms(null));
    }
}
