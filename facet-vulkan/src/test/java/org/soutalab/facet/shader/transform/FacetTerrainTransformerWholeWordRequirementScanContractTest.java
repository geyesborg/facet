package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@code detectVertexRequirements} finds each of the eight attribute
 * names with {@code indexOf} plus a word-boundary verify instead of
 * {@code contains} guards plus regex finds. Batch benchmarking showed a
 * whole-source token scan slower than the old guards when names are
 * absent or some are present; indexOf keeps the vectorized rejection.
 * The ruling is the old word-boundary patterns' unchanged: longer
 * identifiers that merely contain a name never count, and a non-ASCII
 * letter delimits just as it did for the regex word boundary.
 */
class FacetTerrainTransformerWholeWordRequirementScanContractTest {

    @Test
    void eachNameAloneSetsOnlyItsRequirement() {
        assertEquals(new TerrainVertexRequirements(true, false, false, false, false),
                FacetTerrainTransformer.detectVertexRequirements("mc_Entity"));
        assertEquals(new TerrainVertexRequirements(false, true, false, false, false),
                FacetTerrainTransformer.detectVertexRequirements("gl_Normal"));
        assertEquals(new TerrainVertexRequirements(false, true, false, false, false),
                FacetTerrainTransformer.detectVertexRequirements("vaNormal"));
        assertEquals(new TerrainVertexRequirements(false, true, false, false, false),
                FacetTerrainTransformer.detectVertexRequirements("iris_Normal"));
        assertEquals(new TerrainVertexRequirements(false, false, true, false, false),
                FacetTerrainTransformer.detectVertexRequirements("at_tangent"));
        assertEquals(new TerrainVertexRequirements(false, false, false, true, false),
                FacetTerrainTransformer.detectVertexRequirements("mc_midTexCoord"));
        assertEquals(new TerrainVertexRequirements(false, false, false, true, false),
                FacetTerrainTransformer.detectVertexRequirements("gl_MultiTexCoord3"));
        assertEquals(new TerrainVertexRequirements(false, false, false, false, true),
                FacetTerrainTransformer.detectVertexRequirements("at_midBlock"));
    }

    @Test
    void allNamesTogetherSetEveryRequirement() {
        assertEquals(new TerrainVertexRequirements(true, true, true, true, true),
                FacetTerrainTransformer.detectVertexRequirements(
                        "attribute vec2 mc_Entity; vec3 n = vaNormal;"
                                + " attribute vec4 at_tangent;"
                                + " attribute vec2 gl_MultiTexCoord3;"
                                + " attribute vec4 at_midBlock;"));
    }

    @Test
    void longerIdentifiersContainingNamesDetectNothing() {
        assertEquals(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "mc_EntityCount xgl_Normal vaNormal2 xiris_Normal at_tangent2"
                                + " mc_midTexCoordExtra gl_MultiTexCoord30 at_midBlockExtra"
                                + " _mc_Entity gl_Normal_"));
    }

    @Test
    void punctuationAndNonAsciiDelimitTokens() {
        assertEquals(new TerrainVertexRequirements(true, true, true, true, true),
                FacetTerrainTransformer.detectVertexRequirements(
                        "(mc_Entity).x;gl_Normal,at_tangent[mc_midTexCoord]éat_midBlocké"));
        assertEquals(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "MC_ENTITY GL_NORMAL VA_NORMAL IRIS_NORMAL AT_TANGENT"
                                + " MC_MIDTEXCOORD GL_MULTITEXCOORD3 AT_MIDBLOCK"));
    }

    @Test
    void nullEmptyAndPlainSourcesDetectNothing() {
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(null));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(""));
        assertEquals(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "#version 120\nvoid main() { gl_Position = ftransform(); }"));
    }
}
