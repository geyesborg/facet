package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.transform.FacetTerrainFetch.FetchUsage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the candidate-jump scan in
 * {@link FacetTerrainFetch#detectUsage}: the scan jumps between
 * {@code facet_} candidates and dispatches on the suffix character,
 * searches {@code iris_LightTexCoord} lazily (only when light is the
 * sole missing flag or the facet pass is exhausted), and falls back to
 * the whole-word token walk when candidates are dense. Every route
 * keeps the whole-word ruling: a name counts only as a maximal run of
 * regex word characters {@code [A-Za-z0-9_]}.
 */
class FacetTerrainFetchDetectUsageCandidateJumpContractTest {

    /** The scan seat with the iris-present flag detectUsage derives. */
    private static FetchUsage scan(String body, boolean shadowPass) {
        return FacetTerrainFetch.scanFetchUsage(
                body, body.contains("iris_LightTexCoord"), shadowPass);
    }

    @Test
    void eachNameCountsThroughTheJump() {
        assertTrue(scan("facet_Color;", false).color());
        assertTrue(scan("facet_TexCoord;", false).texCoord());
        assertTrue(scan("facet_LightCoord;", false).lightCoord());
        assertTrue(scan("facet_Normal;", false).normal());
        assertTrue(scan("facet_fetchTangent();", false).normal());
        assertTrue(scan("iris_LightTexCoord.xy;", false).lightCoord());
        assertEquals(new FetchUsage(false, false, false, false, false),
                scan("void main() { }", false));
        // A name at the very end of the body, with no trailing delimiter.
        assertTrue(scan("x = facet_Normal", false).normal());
        assertTrue(scan("x = iris_LightTexCoord", false).lightCoord());
    }

    @Test
    void gluedAndNearMissCandidatesStayUnmatched() {
        String body = "facet_Color2 xfacet_TexCoord facet_LightCoord2 facet_Normalized"
                + " facet_fetchTangents 1facet_Color facet_Color_ _facet_Normal"
                + " xiris_LightTexCoord iris_LightTexCoord2 facet_facet_Color";
        assertEquals(new FetchUsage(false, false, false, false, false),
                scan(body, false));
        // A glued candidate does not hide a later whole-word use.
        assertTrue(scan(
                "xfacet_Color facet_Color;", false).color());
        assertTrue(scan(
                "xiris_LightTexCoord iris_LightTexCoord;", false).lightCoord());
    }

    @Test
    void nonAsciiDelimitsOnBothRoutes() {
        FetchUsage usage = scan(
                "éfacet_Coloré(facet_TexCoord).facet_Normal", false);
        assertTrue(usage.color());
        assertTrue(usage.texCoord());
        assertTrue(usage.normal());
        assertFalse(usage.lightCoord());
        assertTrue(scan(
                "éiris_LightTexCoordé", false).lightCoord());
    }

    @Test
    void lazyIrisCompletesOnlyLightAndFacetLightStillCounts() {
        // Light solely from iris, before and after the facet names.
        assertEquals(new FetchUsage(true, true, true, true, true),
                scan(
                        "iris_LightTexCoord facet_Color facet_TexCoord facet_Normal", false));
        assertEquals(new FetchUsage(true, true, true, true, true),
                scan(
                        "facet_Color facet_TexCoord facet_Normal iris_LightTexCoord", false));
        // No iris use: facet_LightCoord after the other names still counts,
        // and a glued facet_LightCoord does not.
        assertTrue(scan(
                "facet_Color facet_TexCoord facet_Normal facet_LightCoord", false).lightCoord());
        assertFalse(scan(
                "facet_Color facet_TexCoord facet_Normal xfacet_LightCoord", false).lightCoord());
        // Shadow pass drops AO even when light comes from iris.
        FetchUsage shadow = scan("iris_LightTexCoord;", true);
        assertTrue(shadow.lightCoord());
        assertFalse(shadow.ao());
    }

    @Test
    void denseCandidatesFallBackWithoutLosingFlags() {
        // 40 dense facet_ candidates trigger the token-walk fallback; an
        // iris use before the dense prefix and real names after it count.
        String dense = "iris_LightTexCoord; " + "facet_x ".repeat(40)
                + "facet_Color; facet_TexCoord; facet_Normal;";
        assertEquals(new FetchUsage(true, true, true, true, true),
                scan(dense, false));
        // Dense near-misses alone set nothing, on either side of the trigger.
        assertEquals(new FetchUsage(false, false, false, false, false),
                scan("facet_Color2 ".repeat(60), false));
        assertEquals(new FetchUsage(false, false, false, false, false),
                scan("facet_".repeat(200), false));
    }

    @Test
    void largeBodiesKeepTheSameRulings() {
        String filler = "vec4 p = vec4(position, 1.0); float d = dot(normal, lightDir);\n";
        StringBuilder large = new StringBuilder();
        while (large.length() <= 20000) {
            large.append(filler);
        }
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage(large.toString(), false));
        // All names early in a large body, and a lone use at the end.
        assertEquals(new FetchUsage(true, true, true, true, true),
                FacetTerrainFetch.detectUsage(
                        "facet_Color facet_TexCoord iris_LightTexCoord facet_Normal " + large,
                        false));
        FetchUsage used = FacetTerrainFetch.detectUsage(large + "facet_Color;", false);
        assertTrue(used.color());
        assertTrue(used.ao());
        assertFalse(used.texCoord());
        // Stripped parts stay invisible through the jump scan.
        assertFalse(FacetTerrainFetch.detectUsage(
                "void facet_terrain_init() { facet_Color = vec4(1.0); }", false).color());
        assertFalse(FacetTerrainFetch.detectUsage(
                "vec4 iris_LightTexCoord;", false).lightCoord());
        assertEquals(FetchUsage.ALL, FacetTerrainFetch.detectUsage(null, false));
        assertEquals(FetchUsage.ALL, FacetTerrainFetch.detectUsage("", true));
    }
}
