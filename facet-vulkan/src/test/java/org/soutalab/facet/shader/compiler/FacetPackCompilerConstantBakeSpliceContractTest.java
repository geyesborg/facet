package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.AlphaTestFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 503 (#1822): the renderStage and alpha-test constant bakes in
 * {@link FacetPackCompiler} ran full-source regex {@code replaceAll} scans
 * for patterns that are literal anchors plus regex whitespace
 * ({@code uniform\s+int\s+renderStage\s*;},
 * {@code uniform\s+float\s+iris_currentAlphaTest\s*;} and the injected
 * discard). They now splice at {@code indexOf} anchors checking exactly
 * those parts. Behaviour is identical by design, so this test pins the
 * rulings rather than failing on the original code; the equivalence proof
 * is the equality corpus in the issue. {@code bakeRenderStage} is private
 * and shares the declaration splice exercised here through the alpha-test
 * declaration.
 */
class FacetPackCompilerConstantBakeSpliceContractTest {

    @Test
    void declarationAndDiscardBakeWithEveryRegexWhitespaceSpelling() {
        String fragment = "uniform\tfloat\niris_currentAlphaTest ;\n"
                + "void main() {\n"
                + "    if(iris_FragData0.a<=iris_currentAlphaTest)discard;\n"
                + "}\n";
        assertEquals("const float iris_currentAlphaTest = 0.0;\n"
                        + "void main() {\n    \n}\n",
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));

        // Vertical tab and form feed are regex whitespace too.
        String odd = "uniform\u000Bfloat\firis_currentAlphaTest\r;\n"
                + "if \u000B( iris_FragData0.a \f<=\r iris_currentAlphaTest ) discard ;\n";
        assertEquals("const float iris_currentAlphaTest = 0.0;\ndiscard;\n",
                FacetPackCompiler.bakeAlphaTest(
                        odd, new AlphaTest(AlphaTestFunction.NEVER, 0.0f)));
    }

    @Test
    void gluedAnchorsStillBakeAndJoinHalves() {
        // The old patterns had no word boundary, so a glued anchor matched
        // and the halves joined; the splice keeps that ruling.
        String fragment = "xuniform float iris_currentAlphaTest;\n"
                + "yif (iris_FragData0.a <= iris_currentAlphaTest) discard;\n";
        assertEquals("xconst float iris_currentAlphaTest = 0.0;\ny\n",
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));
    }

    @Test
    void nearMissesStayVerbatim() {
        // Longer names, a bare < comparison, a non-breaking space (not
        // regex whitespace), a missing semicolon, and a discard with a
        // longer name are all non-matches, exactly as the patterns ruled.
        String fragment = "uniform float iris_currentAlphaTestExtra;\n"
                + "uniform\u00A0float iris_currentAlphaTest;\n"
                + "uniform float iris_currentAlphaTest\n"
                + "if (iris_FragData0.a < iris_currentAlphaTest) discard;\n"
                + "if (iris_FragData0.a <= iris_currentAlphaTest) discardx;\n";
        assertEquals(fragment,
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));
    }

    @Test
    void failedCandidateDoesNotHideALaterMatch() {
        String fragment = "uniform vec4 iris_currentAlphaTest;\n"
                + "uniform float iris_currentAlphaTest;\n"
                + "if (x) discard;\n"
                + "if (iris_FragData0.a <= iris_currentAlphaTest) discard;\n";
        assertEquals("uniform vec4 iris_currentAlphaTest;\n"
                        + "const float iris_currentAlphaTest = 0.0;\n"
                        + "if (x) discard;\n\n",
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));
    }

    @Test
    void everyMatchBakesAndAbsentLiteralReturnsTheSameSource() {
        String fragment = "uniform float iris_currentAlphaTest;\n"
                + "uniform float iris_currentAlphaTest;\n";
        assertEquals("const float iris_currentAlphaTest = 0.0;\n"
                        + "const float iris_currentAlphaTest = 0.0;\n",
                FacetPackCompiler.bakeAlphaTest(fragment, AlphaTest.ALWAYS));

        String absent = "uniform mat4 modelViewMatrix;\nvoid main() {}\n";
        assertSame(absent, FacetPackCompiler.bakeAlphaTest(absent, AlphaTest.ALWAYS));
    }
}
