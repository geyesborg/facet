package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1822 next46: {@code TerrainSectionStore.reducePackedTranslucent} decodes the
 * translucent axis words straight out of the raw {@code int[]} (word0/word1) instead of
 * materialising one {@link PackedAxisQuad} record per quad on the per-build worker path.
 * The contract is value equivalence with the record form: the words below are packed by
 * {@link PackedAxisQuad#of} itself, and the expected centroids are the record
 * derivation's (min corner plus half-extents off the quad's plane, per axis), so a wrong
 * bit offset in the direct decode fails here.
 */
class ReducePackedTranslucent1822Next46ContractTest {

    private static int[] wordsOf(PackedAxisQuad... quads) {
        int[] words = new int[quads.length * 4];
        for (int i = 0; i < quads.length; i++) {
            words[i * 4] = quads[i].word0();
            words[i * 4 + 1] = quads[i].word1();
            words[i * 4 + 2] = quads[i].word2();
            words[i * 4 + 3] = quads[i].word3();
        }
        return words;
    }

    private static PackedAxisQuad quad(int minX, int minY, int minZ, int axis,
                                       int extentU, int extentV) {
        return PackedAxisQuad.of(minX, minY, minZ, axis, false, extentU, extentV,
                7, 3, 5, 15, 15, 255, 0, 0, 0, 0);
    }

    @Test
    void centroidsDecodePerAxisFromRawWords() {
        int[] words = wordsOf(
                quad(2, 3, 4, 0, 5, 7),
                quad(1, 2, 3, 1, 4, 6),
                quad(5, 6, 7, 2, 3, 9));
        TerrainSectionStore.TranslucentMeta meta =
                TerrainSectionStore.reducePackedTranslucent(words, 3, new int[0], 0);
        assertArrayEquals(new float[]{
                2f, 6.5f, 6.5f,
                3f, 2f, 6f,
                6.5f, 10.5f, 7f}, meta.centroids(), 0.0f);
        assertFalse(meta.coplanar(), "three different axes cannot be coplanar");
    }

    @Test
    void coplanarTracksPlaneCoordinateOfDecodedAxis() {
        int[] samePlane = wordsOf(quad(4, 0, 0, 0, 2, 2), quad(4, 9, 9, 0, 1, 1));
        assertTrue(TerrainSectionStore
                .reducePackedTranslucent(samePlane, 2, new int[0], 0).coplanar());
        int[] otherPlane = wordsOf(quad(4, 0, 0, 0, 2, 2), quad(5, 9, 9, 0, 1, 1));
        assertFalse(TerrainSectionStore
                .reducePackedTranslucent(otherPlane, 2, new int[0], 0).coplanar());
    }

    @Test
    void emptyInputIsTheSharedEmptyMeta() {
        TerrainSectionStore.TranslucentMeta meta =
                TerrainSectionStore.reducePackedTranslucent(new int[0], 0, new int[0], 0);
        assertEquals(0, meta.centroids().length);
        assertTrue(meta.coplanar());
    }

    @Test
    void generalQuadCentroidFollowsTheAxisOnes() {
        int[] axisWords = wordsOf(quad(0, 0, 0, 1, 16, 16));
        int[] generalWords = new int[GeneralQuad.WORD_COUNT];
        // Corners (0,0,0) (2,0,0) (2,0,2) (0,0,2): centroid (1,0,1), plane axis 1 at 0.
        float[] corners = {0, 0, 0, 2, 0, 0, 2, 0, 2, 0, 0, 2};
        for (int i = 0; i < corners.length; i++) {
            generalWords[i] = Float.floatToRawIntBits(corners[i]);
        }
        TerrainSectionStore.TranslucentMeta meta = TerrainSectionStore
                .reducePackedTranslucent(axisWords, 1, generalWords, 1);
        assertArrayEquals(new float[]{8f, 0f, 8f, 1f, 0f, 1f}, meta.centroids(), 0.0f);
        assertTrue(meta.coplanar(), "axis-1 plane at y=0 agrees with the general quad");
    }
}
