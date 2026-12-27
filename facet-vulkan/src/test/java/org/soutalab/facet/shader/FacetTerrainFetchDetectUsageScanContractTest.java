package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.transform.FacetTerrainFetch;
import org.soutalab.facet.shader.transform.FacetTerrainFetch.FetchUsage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the whole-word token scan in
 * {@link FacetTerrainFetch#detectUsage}: a name counts only as a maximal
 * run of regex word characters {@code [A-Za-z0-9_]}, exactly the old
 * {@code \bname\b} ruling, and uses inside the stripped init function /
 * light declaration stay invisible.
 */
class FacetTerrainFetchDetectUsageScanContractTest {

    @Test
    void eachNameCountsOnItsOwn() {
        assertTrue(FacetTerrainFetch.detectUsage("facet_Color;", false).color());
        assertTrue(FacetTerrainFetch.detectUsage("facet_TexCoord;", false).texCoord());
        assertTrue(FacetTerrainFetch.detectUsage("facet_LightCoord;", false).lightCoord());
        assertTrue(FacetTerrainFetch.detectUsage("iris_LightTexCoord.xy;", false).lightCoord());
        assertTrue(FacetTerrainFetch.detectUsage("facet_Normal;", false).normal());
        assertTrue(FacetTerrainFetch.detectUsage("facet_fetchTangent();", false).normal());
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage("void main() { }", false));
        assertEquals(FetchUsage.ALL, FacetTerrainFetch.detectUsage(null, false));
        assertEquals(FetchUsage.ALL, FacetTerrainFetch.detectUsage("", true));
    }

    @Test
    void longerOrGluedNamesStayUnmatched() {
        String body = "facet_Color2 xfacet_TexCoord facet_LightCoord2 facet_Normalized"
                + " facet_fetchTangents 1facet_Color facet_Color_ _facet_Normal";
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage(body, false));
    }

    @Test
    void nonAsciiAndPunctuationDelimit() {
        FetchUsage usage = FacetTerrainFetch.detectUsage(
                "éfacet_Coloré(facet_TexCoord).facet_Normal", false);
        assertTrue(usage.color());
        assertTrue(usage.texCoord());
        assertTrue(usage.normal());
        assertFalse(usage.lightCoord());
    }

    @Test
    void strippedPartsStayInvisibleAndJunctionStillCounts() {
        String initOnly = "void facet_terrain_init() { facet_Color = vec4(1.0); }";
        assertFalse(FacetTerrainFetch.detectUsage(initOnly, false).color());
        assertFalse(FacetTerrainFetch.detectUsage(
                "vec4 iris_LightTexCoord;", false).lightCoord());
        // Stripping joins the halves, so the joined name is a real use.
        assertTrue(FacetTerrainFetch.detectUsage(
                "facet_Colvoid facet_terrain_init() { }or;", false).color());
        // Shadow pass drops AO even when colour is consumed.
        FetchUsage shadow = FacetTerrainFetch.detectUsage("facet_Color;", true);
        assertTrue(shadow.color());
        assertFalse(shadow.ao());
    }

    @Test
    void largeNameFreeBodySetsNoFlagsAndLargeUsedBodyStillCounts() {
        String filler = "vec4 p = vec4(position, 1.0); float d = dot(normal, lightDir);\n";
        StringBuilder large = new StringBuilder();
        while (large.length() <= 8192) {
            large.append(filler);
        }
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage(large.toString(), false));
        // Near-miss names in a large body still set nothing.
        assertEquals(new FetchUsage(false, false, false, false, false),
                FacetTerrainFetch.detectUsage(large + "facet_Color2 xfacet_Normal", false));
        // A real use at the end of a large body still counts, AO included.
        FetchUsage used = FacetTerrainFetch.detectUsage(large + "facet_Color;", false);
        assertTrue(used.color());
        assertTrue(used.ao());
        assertFalse(used.texCoord());
    }

    @Test
    void allFourFlagsTogether() {
        String body = "facet_Color facet_TexCoord iris_LightTexCoord facet_fetchTangent";
        assertEquals(new FetchUsage(true, true, true, true, true),
                FacetTerrainFetch.detectUsage(body, false));
    }
}
