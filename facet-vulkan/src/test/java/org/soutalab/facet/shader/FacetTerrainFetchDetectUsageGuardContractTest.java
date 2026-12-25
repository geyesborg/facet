package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.transform.FacetTerrainFetch;
import org.soutalab.facet.shader.transform.FacetTerrainFetch.FetchUsage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the absent-literal guards in
 * {@link FacetTerrainFetch#detectUsage}: each scan pattern requires its
 * literal, so skipping the scan when the literal is absent must not change
 * the detected usage. When the literal is present the original word-boundary
 * pattern still decides, so longer names stay unmatched and uses inside the
 * stripped init function / light declaration stay invisible.
 */
class FacetTerrainFetchDetectUsageGuardContractTest {

    @Test
    void absentLiteralsDetectNothing() {
        FetchUsage usage = FacetTerrainFetch.detectUsage(
                "void main() { gl_Position = ftransform(); }", false);
        assertEquals(new FetchUsage(false, false, false, false, false), usage);
        assertEquals(FetchUsage.ALL, FacetTerrainFetch.detectUsage(null, false));
        assertEquals(FetchUsage.ALL, FacetTerrainFetch.detectUsage("", true));
    }

    @Test
    void eachWholeWordUseIsDetected() {
        String body = """
                void main() {
                    vec4 c = facet_Color;
                    vec2 uv = facet_TexCoord;
                    vec2 lm = facet_LightCoord;
                    vec3 n = facet_Normal;
                }
                """;
        assertEquals(new FetchUsage(true, true, true, true, true),
                FacetTerrainFetch.detectUsage(body, false));
        // Shadow pass drops AO even when colour/light are consumed.
        assertFalse(FacetTerrainFetch.detectUsage(body, true).ao());
        assertTrue(FacetTerrainFetch.detectUsage(
                "vec2 lm = iris_LightTexCoord.xy;", false).lightCoord());
        assertTrue(FacetTerrainFetch.detectUsage(
                "vec3 t = facet_fetchTangent();", false).normal());
    }

    @Test
    void longerNamesStayUnmatched() {
        String body = """
                facet_Color2 = vec4(1.0);
                xfacet_TexCoord = vec2(0.0);
                facet_LightCoord2 = vec2(0.0);
                facet_Normalized = vec3(0.0);
                facet_fetchTangents();
                """;
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage(body, false));
    }

    @Test
    void usesInsideStrippedInitAndDeclarationStayInvisible() {
        String initOnly = "void facet_terrain_init() {"
                + " facet_Color = vec4(1.0); facet_Normal = vec3(0.0); }";
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage(initOnly, false));
        assertFalse(FacetTerrainFetch.detectUsage(
                "vec4 iris_LightTexCoord;", false).lightCoord());
        // A real use outside the stripped parts is still detected.
        FetchUsage usage = FacetTerrainFetch.detectUsage(
                initOnly + "\nvec4 iris_LightTexCoord;\nvec4 c = facet_Color;", false);
        assertTrue(usage.color());
        assertFalse(usage.normal());
        assertFalse(usage.lightCoord());
    }
}
