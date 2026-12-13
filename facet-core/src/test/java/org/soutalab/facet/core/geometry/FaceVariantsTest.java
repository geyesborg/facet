package org.soutalab.facet.core.geometry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FaceVariantsTest {

    /** Vanilla's own 64-bit arithmetic: MathHelper.getPositionRandom, then WeightedBakedModel's pick. */
    private static int vanillaPick(int x, int y, int z) {
        long i = (long) (x * 3129871) ^ (long) z * 116129781L ^ (long) y;
        long random = i * i * 42317861L + i * 11L;
        return Math.abs((int) random >> 16) % 4;
    }

    @Test
    void thirtyTwoBitPickMatchesVanillaAcrossTheWorld() {
        java.util.Random random = new java.util.Random(1122);
        int[] seen = new int[4];
        for (int n = 0; n < 200_000; n++) {
            int x = random.nextInt(60_000_000) - 30_000_000;
            int y = random.nextInt(256);
            int z = random.nextInt(60_000_000) - 30_000_000;
            assertEquals(vanillaPick(x, y, z), FaceVariants.pick(x, y, z), x + "," + y + "," + z);
            seen[FaceVariants.pick(x, y, z)]++;
        }
        for (int count : seen) {
            assertEquals(50_000, count, 5_000, "all four variants are used about equally");
        }
    }

    @Test
    void everyClassIsRecognisedFromItsOwnOrientations() {
        for (boolean horizontal : new boolean[]{false, true}) {
            for (int c = 1; c <= (horizontal ? 3 : 1); c++) {
                int[] orientations = new int[4];
                for (int v = 0; v < 4; v++) {
                    orientations[v] = FaceVariants.orientation(c, horizontal, v);
                }
                assertEquals(c, FaceVariants.classify(horizontal, orientations));
                assertEquals(0, orientations[0], "the first variant is the canonical face");
            }
        }
    }

    @Test
    void otherListsKeepTheFirstVariant() {
        assertEquals(FaceVariants.NONE, FaceVariants.classify(true, new int[]{0, 0, 0, 0}));
        assertEquals(FaceVariants.NONE, FaceVariants.classify(false, new int[]{0, 5, 3, 6}));
        assertEquals(FaceVariants.NONE, FaceVariants.classify(true, new int[]{0, 1}));
    }

    @Test
    void classRidesInWordOneWithoutTouchingItsNeighbours() {
        int word = PackedAxisQuad.packWord0(16, 15, 14, 2, true, 4095, 4095, 255);
        for (int c = 0; c < 4; c++) {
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
