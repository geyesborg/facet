package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contract test for {@link StaticBeModelHarvest#addBackFaces}: the plain
 * snapshot-size loop appends exactly the back faces the original
 * {@code quads.stream().map(Quad::backFace).toList()} pipeline appended, in
 * the same order, without re-processing the appended faces.
 */
class StaticBeBackFacesLoopContractTest {

    private static StaticBeModelHarvest.Quad quad(Random random) {
        float[] positions = new float[12];
        float[] uvs = new float[8];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = random.nextFloat();
        }
        for (int i = 0; i < uvs.length; i++) {
            uvs[i] = random.nextFloat();
        }
        return new StaticBeModelHarvest.Quad(positions, uvs, random.nextInt());
    }

    private static void assertSameQuad(StaticBeModelHarvest.Quad expected,
                                       StaticBeModelHarvest.Quad actual) {
        assertArrayEquals(expected.positions(), actual.positions());
        assertArrayEquals(expected.uvs(), actual.uvs());
        assertEquals(expected.normalPacked(), actual.normalPacked());
    }

    private static void assertMatchesOracle(List<StaticBeModelHarvest.Quad> input) {
        List<StaticBeModelHarvest.Quad> oracle = new ArrayList<>(input);
        oracle.addAll(oracle.stream().map(StaticBeModelHarvest.Quad::backFace).toList());
        List<StaticBeModelHarvest.Quad> actual = new ArrayList<>(input);
        StaticBeModelHarvest.addBackFaces(actual);
        assertEquals(oracle.size(), actual.size());
        assertEquals(input.size() * 2, actual.size());
        for (int i = 0; i < oracle.size(); i++) {
            if (i < input.size()) {
                assertSame(input.get(i), actual.get(i));
            }
            assertSameQuad(oracle.get(i), actual.get(i));
        }
    }

    @Test
    void emptyListStaysEmpty() {
        assertMatchesOracle(List.of());
    }

    @Test
    void singleQuadDoublesWithItsBackFace() {
        assertMatchesOracle(List.of(quad(new Random(1L))));
    }

    @Test
    void bedSizedListMatchesStreamOracle() {
        Random random = new Random(2L);
        List<StaticBeModelHarvest.Quad> quads = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            quads.add(quad(random));
        }
        assertMatchesOracle(quads);
    }

    @Test
    void randomizedListsMatchStreamOracle() {
        Random random = new Random(3L);
        for (int trial = 0; trial < 500; trial++) {
            List<StaticBeModelHarvest.Quad> quads = new ArrayList<>();
            int count = random.nextInt(25);
            for (int i = 0; i < count; i++) {
                quads.add(quad(random));
            }
            assertMatchesOracle(quads);
        }
    }

    @Test
    void backFaceReversesCornerOrder() {
        float[] positions = new float[12];
        float[] uvs = new float[8];
        for (int i = 0; i < positions.length; i++) {
            positions[i] = i;
        }
        for (int i = 0; i < uvs.length; i++) {
            uvs[i] = i;
        }
        List<StaticBeModelHarvest.Quad> quads = new ArrayList<>(
                List.of(new StaticBeModelHarvest.Quad(positions, uvs, 7)));
        StaticBeModelHarvest.addBackFaces(quads);
        assertArrayEquals(new float[]{9, 10, 11, 6, 7, 8, 3, 4, 5, 0, 1, 2},
                quads.get(1).positions());
        assertArrayEquals(new float[]{6, 7, 4, 5, 2, 3, 0, 1}, quads.get(1).uvs());
        assertEquals(7, quads.get(1).normalPacked());
    }
}
