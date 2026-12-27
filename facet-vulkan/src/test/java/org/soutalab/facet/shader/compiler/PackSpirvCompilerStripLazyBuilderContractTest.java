package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The dead-output strip passes build their copy buffer only at the first
 * output actually stripped, so a source with nothing to strip returns null
 * without allocating a source-length StringBuilder. The rulings are
 * unchanged: dead fragment locations are demoted while dual-source, array
 * and interface-block outputs stay, and unrequired vertex varyings are
 * demoted while required, array and matrix-overlapping ones stay.
 */
class PackSpirvCompilerStripLazyBuilderContractTest {

    private static final String FRAGMENT = """
            #version 450
            layout(location = 0) out vec4 out0;
            layout(location = 1) out vec4 out1;
            layout(location = 2, index = 1) out vec4 outDual;
            layout(location = 3) out vec4 outArr[2];
            layout(location = 4) out Block { vec4 c; } outBlock;
            void main() { out0 = vec4(1.0); out1 = vec4(2.0); }
            """;

    private static final String VERTEX = """
            #version 450
            layout(location = 0) out vec3 vNormal;
            layout(location = 1) out vec2 vUv;
            layout(location = 2) out vec4 vArr[2];
            layout(location = 4) out mat4 vMat;
            void main() { gl_Position = vec4(0.0); }
            """;

    @Test
    void deadFragmentLocationIsStillDemotedAndConservativeFormsKept() {
        String stripped = PackSpirvCompiler.stripDeadFragOutputs(FRAGMENT, Set.of(1, 2, 3, 4));
        assertTrue(stripped.contains("layout(location = 0) out vec4 out0;"), stripped);
        assertFalse(stripped.contains("layout(location = 1) out vec4 out1;"), stripped);
        assertTrue(stripped.contains("vec4 out1;"), stripped);
        assertTrue(stripped.contains("layout(location = 2, index = 1) out vec4 outDual;"), stripped);
        assertTrue(stripped.contains("layout(location = 3) out vec4 outArr[2];"), stripped);
        assertTrue(stripped.contains("layout(location = 4) out Block { vec4 c; } outBlock;"),
                stripped);
    }

    @Test
    void fragmentWithNothingDeadStillReturnsNull() {
        assertNull(PackSpirvCompiler.stripDeadFragOutputs(FRAGMENT, Set.of(9)));
        assertNull(PackSpirvCompiler.stripDeadFragOutputs(FRAGMENT, Set.of()));
        assertNull(PackSpirvCompiler.stripDeadFragOutputs("", Set.of(1)));
        assertNull(PackSpirvCompiler.stripDeadFragOutputs(null, Set.of(1)));
        // Only conservative forms at dead locations: still nothing stripped.
        assertNull(PackSpirvCompiler.stripDeadFragOutputs(FRAGMENT, Set.of(2, 3, 4)));
    }

    @Test
    void unrequiredVertexVaryingIsStillDemotedAndRequiredKept() {
        // Location 6 is inside the mat4 at location 4, so the matrix stays.
        String stripped = PackSpirvCompiler.stripVertOutputsForDepthPrepass(VERTEX, Set.of(1, 6));
        assertFalse(stripped.contains("layout(location = 0) out vec3 vNormal;"), stripped);
        assertTrue(stripped.contains("vec3 vNormal;"), stripped);
        assertTrue(stripped.contains("layout(location = 1) out vec2 vUv;"), stripped);
        // Array and matrix varyings may overlap required locations: kept.
        assertTrue(stripped.contains("layout(location = 2) out vec4 vArr[2];"), stripped);
        assertTrue(stripped.contains("layout(location = 4) out mat4 vMat;"), stripped);
    }

    @Test
    void vertexWithNothingToStripStillReturnsNull() {
        assertNull(PackSpirvCompiler.stripVertOutputsForDepthPrepass(
                VERTEX, Set.of(0, 1, 2, 4)));
        assertNull(PackSpirvCompiler.stripVertOutputsForDepthPrepass("", Set.of()));
        assertNull(PackSpirvCompiler.stripVertOutputsForDepthPrepass(null, Set.of()));
        // An output interface block refuses the whole strip, as before.
        assertNull(PackSpirvCompiler.stripVertOutputsForDepthPrepass(
                "layout(location = 0) out Block { vec3 n; } v;\n", Set.of()));
    }

    @Test
    void strippedTextIsExactlyTheSourceMinusTheDemotedQualifiers() {
        assertEquals("#version 450\nvec4 out1;\nvoid main() {}\n",
                PackSpirvCompiler.stripDeadFragOutputs(
                        "#version 450\nlayout(location = 1) out vec4 out1;\nvoid main() {}\n",
                        Set.of(1)));
        assertEquals("#version 450\nvec3 vNormal;\nvoid main() {}\n",
                PackSpirvCompiler.stripVertOutputsForDepthPrepass(
                        "#version 450\nlayout(location = 0) out vec3 vNormal;\nvoid main() {}\n",
                        Set.of()));
    }
}
