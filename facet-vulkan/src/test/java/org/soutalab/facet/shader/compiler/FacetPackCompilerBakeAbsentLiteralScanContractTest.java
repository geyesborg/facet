package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.AlphaTestFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 194 (#1822): the per-program constant bakes in
 * {@link FacetPackCompiler} ran full-source regex {@code replaceAll} scans
 * on every stage, even though each pattern requires a literal name
 * ({@code entityId}, {@code currentRenderedItemId}, {@code renderStage},
 * {@code iris_currentAlphaTest}) that most stages never mention. A bake now
 * skips its scan when the literal is absent; when it is present the original
 * patterns still decide, so near-miss spellings stay untouched exactly as
 * before. {@code bakeRenderStage} is private, so its identical guard is
 * covered by the mirror oracle rather than here.
 */
class FacetPackCompilerBakeAbsentLiteralScanContractTest {

    @Test
    void absentLiteralsReturnTheSameSourceWithoutScanning() {
        String source = """
                #version 450
                uniform mat4 modelViewMatrix;
                void main() {
                    gl_Position = modelViewMatrix * vec4(1.0);
                }
                """;
        // Same reference back proves the replaceAll scans were skipped.
        assertSame(source, FacetPackCompiler.bakeShadowTerrainIds(source));
        assertSame(source, FacetPackCompiler.bakeAlphaTest(source, AlphaTest.ALWAYS));

        // Case matters: capitalised near-misses are not the required literals.
        String capitalised = "uniform int EntityId;\nuniform float Iris_currentAlphaTest;\n";
        assertSame(capitalised, FacetPackCompiler.bakeShadowTerrainIds(capitalised));
        assertSame(capitalised,
                FacetPackCompiler.bakeAlphaTest(capitalised, AlphaTest.ALWAYS));

        assertNull(FacetPackCompiler.bakeShadowTerrainIds(null));
        assertNull(FacetPackCompiler.bakeAlphaTest(null, AlphaTest.ALWAYS));
    }

    @Test
    void presentLiteralsStillBakeExactlyAsBefore() {
        String source = """
                uniform highp int entityId = 3;
                uniform int currentRenderedItemId;
                void main() {
                    if (entityId > 0) discard;
                }
                """;
        String expected = """
                const int entityId = -1;
                const int currentRenderedItemId = -1;
                void main() {
                    if (entityId > 0) discard;
                }
                """;
        assertEquals(expected, FacetPackCompiler.bakeShadowTerrainIds(source));

        // Only one of the two names present: the other scan is skipped and
        // the present one still bakes.
        assertEquals("const int entityId = -1;\n",
                FacetPackCompiler.bakeShadowTerrainIds("uniform int entityId;\n"));
        assertEquals("const int currentRenderedItemId = -1;\n",
                FacetPackCompiler.bakeShadowTerrainIds(
                        "uniform lowp int currentRenderedItemId;\n"));

        String fragment = """
                uniform float iris_currentAlphaTest;
                void main() {
                    if (iris_FragData0.a <= iris_currentAlphaTest) discard;
                }
                """;
        assertEquals("const float iris_currentAlphaTest = 0.0;\n"
                        + "void main() {\n    \n}\n",
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));
        assertEquals("""
                const float iris_currentAlphaTest = 0.0;
                void main() {
                    discard;
                }
                """, FacetPackCompiler.bakeAlphaTest(
                fragment, new AlphaTest(AlphaTestFunction.NEVER, 0.0f)));
    }

    @Test
    void presentLiteralWithoutAPatternMatchIsLeftUntouched() {
        // Longer names and comment mentions are not declaration matches.
        String source = """
                uniform int entityIdExtra;
                uniform int currentRenderedItemIdExtra;
                // entityId and currentRenderedItemId mentioned in a comment
                """;
        assertEquals(source, FacetPackCompiler.bakeShadowTerrainIds(source));

        String fragment = """
                uniform float iris_currentAlphaTestExtra;
                void main() {
                    if (iris_FragData0.a < iris_currentAlphaTest) discard;
                }
                """;
        assertEquals(fragment,
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));
    }
}
