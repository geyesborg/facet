package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Each detection pattern requires one of its attribute-name literals
 * ({@code mc_Entity}, {@code gl_Normal}/{@code vaNormal}/{@code iris_Normal},
 * {@code at_tangent}, {@code mc_midTexCoord}/{@code gl_MultiTexCoord3},
 * {@code at_midBlock}), so a source without that literal cannot match and
 * the full-source regex scan is skipped. When a literal is present the
 * original word-boundary pattern still decides, including for longer
 * identifiers that merely contain it.
 */
class FacetTerrainTransformerAbsentLiteralScanContractTest {

    @Test
    void absentLiteralsDetectNothing() {
        assertEquals(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "#version 120\nvoid main() { gl_Position = ftransform(); }"));
        // Capitalised near-misses are not the literals the patterns require.
        assertEquals(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "MC_ENTITY GL_NORMAL VA_NORMAL IRIS_NORMAL AT_TANGENT"
                                + " MC_MIDTEXCOORD GL_MULTITEXCOORD3 AT_MIDBLOCK"));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(null));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(""));
    }

    @Test
    void presentLiteralsStillDecidedByTheOriginalPatterns() {
        assertEquals(new TerrainVertexRequirements(true, false, false, false, false),
                FacetTerrainTransformer.detectVertexRequirements("vec4 e = mc_Entity;"));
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
        assertEquals(new TerrainVertexRequirements(true, true, true, true, true),
                FacetTerrainTransformer.detectVertexRequirements(
                        "mc_Entity gl_Normal at_tangent mc_midTexCoord at_midBlock"));
    }

    @Test
    void longerIdentifiersContainingTheLiteralsDetectNothing() {
        assertEquals(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "mc_EntityCount xgl_Normal vaNormal2 xiris_Normal at_tangent2"
                                + " mc_midTexCoordExtra gl_MultiTexCoord30 at_midBlockExtra"));
    }
}
