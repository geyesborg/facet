package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 508 (#1822): {@code bakeShadowTerrainIds} ran a full-source
 * regex {@code replaceAll} scan per shadow id on every stage mentioning
 * the name, for patterns that are literal anchors, an optional precision
 * qualifier, regex whitespace and an optional initializer
 * ({@code uniform\s+(?:(?:highp|mediump|lowp)\s+)?int\s+<name>(?:\s*=\s*[^;,]+)?\s*;}).
 * It now splices at {@code uniform} anchors checking exactly those parts,
 * in the same per-name order. Behaviour is identical by design, so this
 * test pins the rulings rather than failing on the original code (except
 * the same-instance cases, where the old {@code replaceAll} copied); the
 * equivalence proof is the equality corpus in the issue.
 */
class FacetPackCompilerShadowTerrainIdSpliceContractTest {

    @Test
    void bothIdsBakeWithPrecisionInitializerAndEveryRegexWhitespace() {
        // Vertical tab and form feed are regex whitespace too.
        String source = "uniform\thighp\nint entityId = 3;\n"
                + "uniform\u000Blowp\fint currentRenderedItemId ;\n"
                + "void main() { if (entityId > 0) discard; }\n";
        assertEquals("const int entityId = -1;\n"
                        + "const int currentRenderedItemId = -1;\n"
                        + "void main() { if (entityId > 0) discard; }\n",
                FacetPackCompiler.bakeShadowTerrainIds(source));
    }

    @Test
    void gluedAnchorStillBakesAndJoinsHalves() {
        // The old patterns had no word boundary, so a glued anchor matched
        // and the halves joined; the splice keeps that ruling.
        assertEquals("xconst int entityId = -1;\n",
                FacetPackCompiler.bakeShadowTerrainIds(
                        "xuniform int entityId;\n"));
    }

    @Test
    void initializerRunsToTheFirstSemicolonAndACommaRefuses() {
        // A whitespace-only initializer still bakes (the pattern's \s*
        // backtracks to give [^;,]+ a character), an empty one and a
        // second declarator after a comma do not, and the initializer
        // ends at the first semicolon even inside a call spelling.
        assertEquals("const int entityId = -1;\n",
                FacetPackCompiler.bakeShadowTerrainIds(
                        "uniform int entityId = ;\n"));
        assertEquals("const int entityId = -1;b);\n",
                FacetPackCompiler.bakeShadowTerrainIds(
                        "uniform int entityId = f(a;b);\n"));

        String refused = "uniform int entityId=;\n"
                + "uniform int entityId = 1, other;\n";
        assertSame(refused, FacetPackCompiler.bakeShadowTerrainIds(refused));
    }

    @Test
    void nearMissesStayVerbatimAndReturnTheSameSource() {
        // Longer names, a non-breaking space (not regex whitespace), a
        // doubled precision qualifier and a missing semicolon are all
        // non-matches, exactly as the patterns ruled.
        String source = "uniform int entityIdExtra;\n"
                + "uniform\u00A0int entityId;\n"
                + "uniform highp highp int entityId;\n"
                + "uniform int entityId\n";
        assertSame(source, FacetPackCompiler.bakeShadowTerrainIds(source));
    }

    @Test
    void failedCandidateDoesNotHideALaterMatchAndEveryMatchBakes() {
        String source = "uniform vec4 entityId;\n"
                + "uniform int entityId;\n"
                + "uniform int entityId;\n";
        assertEquals("uniform vec4 entityId;\n"
                        + "const int entityId = -1;\n"
                        + "const int entityId = -1;\n",
                FacetPackCompiler.bakeShadowTerrainIds(source));
    }

    @Test
    void perNameOrderIsKeptForANestedDeclarationSpelling() {
        // entityId bakes first, then the currentRenderedItemId pass sees
        // the rewritten initializer and bakes up to its first semicolon,
        // exactly as the two sequential replaceAll scans ruled.
        assertEquals("const int currentRenderedItemId = -1; ;\n",
                FacetPackCompiler.bakeShadowTerrainIds(
                        "uniform int currentRenderedItemId"
                                + " = uniform int entityId; ;\n"));
    }

    @Test
    void absentLiteralAndNullReturnUnchanged() {
        String absent = "uniform mat4 modelViewMatrix;\nvoid main() {}\n";
        assertSame(absent, FacetPackCompiler.bakeShadowTerrainIds(absent));
        assertNull(FacetPackCompiler.bakeShadowTerrainIds(null));
    }
}
