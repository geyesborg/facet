package org.soutalab.facet.core.geometry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FaceVariantsTest {

    /** Vanilla's own 64-bit arithmetic: MathHelper.getPositionRandom, then WeightedBakedModel's pick. */
    private static int vanillaPick(int x, int y, int z) {
        long i = (long) (x * 3129871) ^ (long) z * 116129781L ^ (long) y;
        long random = i * i * 42317861L + i * 11L;
        return Math.abs((int) random >> 16);
    }

    @Test
    void thirtyTwoBitPickMatchesVanillaAcrossTheWorld() {
        java.util.Random random = new java.util.Random(1122);
        int[] seen = new int[4];
        for (int n = 0; n < 200_000; n++) {
            int x = random.nextInt(60_000_000) - 30_000_000;
            int y = random.nextInt(256);
            int z = random.nextInt(60_000_000) - 30_000_000;
            assertEquals(vanillaPick(x, y, z), FaceVariants.positionPick(x, y, z), x + "," + y + "," + z);
            seen[FaceVariants.positionPick(x, y, z) % 4]++;
        }
        for (int count : seen) {
            assertEquals(50_000, count, 5_000, "all four variants are used about equally");
        }
    }

    @Test
    void everyClassIsRecognisedFromItsOwnOrientations() {
        for (int side = 0; side < 6; side++) {
            for (int c : side < 2 ? new int[]{1, 2, 3, 4} : new int[]{1, 4}) {
                int[] orientations = new int[FaceVariants.variants(c)];
                for (int v = 0; v < orientations.length; v++) {
                    orientations[v] = FaceVariants.orientation(c, side, v);
                }
                assertEquals(c, FaceVariants.classify(side, orientations));
                assertEquals(0, orientations[0], "the first variant is the canonical face");
            }
        }
    }

    /**
     * The turns vanilla's FaceBakery gives a cube_all face under netherrack's sixteen variants
     * (y = 0, 90, 180, 270 and within each x = 0, 90, 180, 270), read from baked quads. Columns:
     * down, up, north, south, west, east.
     */
    private static final int[][] NETHERRACK = {
            {0, 0, 0, 0, 0, 0}, {3, 0, 3, 0, 5, 6}, {0, 0, 3, 3, 3, 3}, {0, 3, 3, 0, 6, 5},
            {5, 6, 0, 0, 0, 0}, {6, 6, 5, 6, 0, 3}, {5, 6, 3, 3, 3, 3}, {5, 5, 6, 5, 0, 3},
            {3, 3, 0, 0, 0, 0}, {0, 3, 0, 3, 6, 5}, {3, 3, 3, 3, 3, 3}, {3, 0, 0, 3, 5, 6},
            {6, 5, 0, 0, 0, 0}, {5, 5, 6, 5, 3, 0}, {6, 5, 3, 3, 3, 3}, {6, 6, 5, 6, 3, 0}};

    @Test
    void tumbledVariantsFollowVanillasBakedNetherrack() {
        for (int side = 0; side < 6; side++) {
            int[] orientations = new int[16];
            for (int v = 0; v < 16; v++) {
                orientations[v] = NETHERRACK[v][side];
                assertEquals(orientations[v], FaceVariants.orientation(FaceVariants.TUMBLED, side, v));
            }
            assertEquals(FaceVariants.TUMBLED, FaceVariants.classify(side, orientations));
        }
    }

    @Test
    void composeAppliesTheSecondOrientationThenTheFirst() {
        // Dyadic UVs, so every flip/swap is exact in float arithmetic.
        float[][] uvs = {{0.25f, 0.75f}, {0.0f, 0.0f}, {1.0f, 0.5f}, {0.125f, 0.375f}};
        float[] inner = new float[2];
        float[] expected = new float[2];
        float[] actual = new float[2];
        for (int first = 0; first < 8; first++) {
            for (int second = 0; second < 8; second++) {
                for (float[] uv : uvs) {
                    FaceVariants.orient(second, uv[0], uv[1], inner);
                    FaceVariants.orient(first, inner[0], inner[1], expected);
                    FaceVariants.orient(FaceVariants.compose(first, second), uv[0], uv[1], actual);
                    assertEquals(expected[0], actual[0], first + " after " + second);
                    assertEquals(expected[1], actual[1], first + " after " + second);
                }
            }
        }
    }

    @Test
    void otherListsKeepTheFirstVariant() {
        assertEquals(FaceVariants.NONE, FaceVariants.classify(1, new int[]{0, 0, 0, 0}));
        assertEquals(FaceVariants.NONE, FaceVariants.classify(2, new int[]{0, 5, 3, 6}));
        assertEquals(FaceVariants.NONE, FaceVariants.classify(1, new int[]{0, 1}));
    }

    @Test
    void classRidesInWordOneWithoutTouchingItsNeighbours() {
        int word = PackedAxisQuad.packWord0(16, 15, 14, 2, true, 4095, 4095, 255);
        for (int c = 0; c <= FaceVariants.TUMBLED; c++) {
            PackedAxisQuad quad = new PackedAxisQuad(word,
                    PackedAxisQuad.withVariantClass(PackedAxisQuad.packWord1(16, 16, 5), c), 0xFFFF, 0xFF000000);
            assertEquals(c, quad.variantClass());
            assertEquals(0, quad.orientation());
            assertEquals(16, quad.extentU());
            assertEquals(16, quad.extentV());
            assertEquals(5, quad.textureIndex());
            assertEquals(255, quad.alpha());
            assertEquals(4095, quad.cellU());
            assertEquals(4095, quad.cellV());
            assertEquals(2, quad.axis());
            assertEquals(16, quad.minX());
        }
    }
}
