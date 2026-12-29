package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

/**
 * The three normal spellings ({@code gl_Normal}, {@code vaNormal},
 * {@code iris_Normal}) are now found by one shared
 * {@code indexOf("Normal")} walk with a prefix verify instead of three
 * whole-source scans. These pins hold the rulings the walk must not
 * change: each spelling counts only as a whole word, a bare or embedded
 * {@code Normal} never counts, a matching prefix with a failed boundary
 * does not stop the walk from finding a later whole word, and the
 * candidate-dense fallback to the per-name scans (after four foreign
 * {@code Normal} candidates) answers exactly as the walk would.
 */
class FacetTerrainTransformerNormalSuffixWalkContractTest {

    private static final TerrainVertexRequirements NORMAL_ONLY =
            new TerrainVertexRequirements(false, true, false, false, false);

    @Test
    void eachSpellingAloneSetsOnlyNormal() {
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements("gl_Normal"));
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements("vaNormal"));
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements("iris_Normal"));
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements(
                        "vec3 n = normalize(gl_Normal);"));
    }

    @Test
    void bareAndEmbeddedNormalDetectNothing() {
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements("Normal"));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "vec3 n = getNormal(pos); float NormalScale;"));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "xgl_Normal gl_Normalx _vaNormal vaNormal9 xiris_Normal iris_Normal_"));
    }

    @Test
    void failedBoundaryDoesNotStopTheWalk() {
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements(
                        "gl_NormalX vaNormal9 iris_Normal_ gl_Normal"));
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements(
                        "Normal getNormal xNormal Normal vaNormal"));
    }

    @Test
    void candidateDenseFallbackAnswersTheSame() {
        // Four foreign candidates hand over to the per-name scans; a whole
        // word after them still counts, and without one nothing counts.
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements(
                        "Normal Normal Normal Normal iris_Normal"));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(
                        "Normal getNormal xNormal aNormal gl_NormalX"));
    }

    @Test
    void nonAsciiDelimitsAsBefore() {
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements("évaNormalé"));
        assertEquals(NORMAL_ONLY,
                FacetTerrainTransformer.detectVertexRequirements("Kgl_Normal"));
    }

    @Test
    void otherRequirementsUnaffected() {
        assertEquals(new TerrainVertexRequirements(true, true, true, true, true),
                FacetTerrainTransformer.detectVertexRequirements(
                        "mc_Entity iris_Normal at_tangent mc_midTexCoord at_midBlock"));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(""));
        assertSame(TerrainVertexRequirements.NONE,
                FacetTerrainTransformer.detectVertexRequirements(null));
    }
}
