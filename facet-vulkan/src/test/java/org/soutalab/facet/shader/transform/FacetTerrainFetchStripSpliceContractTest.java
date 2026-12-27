package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the indexOf strip splices in
 * {@link FacetTerrainFetch#detectUsage}: each ruling is exactly the old
 * regex pattern's ({@code void\s+facet_terrain_init\s*\(\s*\)\s*\{[^}]*\}}
 * and {@code vec4\s+iris_LightTexCoord\s*;}), including the regex
 * whitespace set, the first closing brace ending the init body, and
 * glued anchors still stripping so the halves join.
 */
class FacetTerrainFetchStripSpliceContractTest {

    @Test
    void initFunctionStripsInEveryWhitespaceSpelling() {
        assertEquals("AB", FacetTerrainFetch.stripTerrainInitFunction(
                "Avoid facet_terrain_init() { facet_Color; }B"));
        assertEquals("", FacetTerrainFetch.stripTerrainInitFunction(
                "void\t\n\u000B\f\r facet_terrain_init \t(\n)\r{ x }"));
        // The body ends at the first closing brace, even a nested-looking one.
        assertEquals(" } tail", FacetTerrainFetch.stripTerrainInitFunction(
                "void facet_terrain_init() { if (x) { } } tail"));
        // Two matches in one body both strip.
        assertEquals("xy", FacetTerrainFetch.stripTerrainInitFunction(
                "xvoid facet_terrain_init(){}yvoid facet_terrain_init() { }"));
    }

    @Test
    void initNearMissesStayVerbatim() {
        String[] verbatim = {
                "voidfacet_terrain_init(){}",
                "void\u00A0facet_terrain_init(){}",
                "void facet_terrain_init2(){}",
                "void facet_terrain_init(x){}",
                "void facet_terrain_init();",
                "void facet_terrain_init() { unclosed",
                "void other(){}",
                "facet_terrain_init(){}",
        };
        for (String body : verbatim) {
            assertSame(body, FacetTerrainFetch.stripTerrainInitFunction(body), body);
        }
        // A failed candidate does not hide a later real match.
        assertEquals("void other(){} ", FacetTerrainFetch.stripTerrainInitFunction(
                "void other(){} void facet_terrain_init(){}"));
    }

    @Test
    void lightDeclarationStripsAndNearMissesStay() {
        assertEquals("AB", FacetTerrainFetch.stripLightDeclaration(
                "Avec4 iris_LightTexCoord;B"));
        assertEquals("", FacetTerrainFetch.stripLightDeclaration(
                "vec4\t\n\u000B\f\r iris_LightTexCoord \t;"));
        assertEquals("xy", FacetTerrainFetch.stripLightDeclaration(
                "xvec4 iris_LightTexCoord;yvec4 iris_LightTexCoord;"));
        String[] verbatim = {
                "vec4iris_LightTexCoord;",
                "vec4\u00A0iris_LightTexCoord;",
                "vec4 iris_LightTexCoord2;",
                "vec4 iris_LightTexCoord",
                "vec4 iris_LightTexCoord = vec4(0.0);",
                "iris_LightTexCoord;",
        };
        for (String body : verbatim) {
            assertSame(body, FacetTerrainFetch.stripLightDeclaration(body), body);
        }
    }

    @Test
    void detectUsageRulingsUnchanged() {
        assertFalse(FacetTerrainFetch.detectUsage(
                "void facet_terrain_init() { facet_Color = vec4(1.0); }", false).color());
        assertFalse(FacetTerrainFetch.detectUsage(
                "vec4 iris_LightTexCoord;", false).lightCoord());
        // Stripping joins the halves, so the joined name is a real use.
        assertTrue(FacetTerrainFetch.detectUsage(
                "facet_Colvoid facet_terrain_init() { }or;", false).color());
        // A non-breaking space is not regex whitespace, so nothing strips
        // and the colour use inside stays visible.
        assertTrue(FacetTerrainFetch.detectUsage(
                "void\u00A0facet_terrain_init() { facet_Color; }", false).color());
        assertTrue(FacetTerrainFetch.detectUsage(
                "vec4\u00A0iris_LightTexCoord;", false).lightCoord());
    }
}
