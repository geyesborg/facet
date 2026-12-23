package org.soutalab.facet.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * The dynamic-light lookup speedup: the funnel/entity paths now read the gather snapshot
 * in place instead of copying it per lookup, the funnel skips the snapshot entirely at the
 * block-light ceiling, and {@code fractionalDynamicLevel} skips the square root for sources
 * that cannot beat the current best (the exact squared-distance test
 * {@code raiseCombinedLight} already had). Light values must not move: this pins the
 * production fractional level against a reference copy of the old unguarded loop over
 * representative and randomised source sets, including the boundary where a contribution
 * exactly equals the best, far/negative/NaN levels, and a full 64-source snapshot.
 */
class FacetLightCacheDynamicLookupContractTest {

    /** The old fractional loop, verbatim: sqrt for every source above the current best. */
    private static double referenceFractional(double px, double py, double pz,
            float[] sources, int count) {
        double best = 0.0D;
        for (int i = 0; i < count; i++) {
            double level = sources[i * 4 + 3];
            if (level <= best) {
                continue;
            }
            double dx = sources[i * 4] - px;
            double dy = sources[i * 4 + 1] - py;
            double dz = sources[i * 4 + 2] - pz;
            double contribution = level - Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (contribution > best) {
                best = contribution;
            }
        }
        return best;
    }

    private static void assertSameFractional(double px, double py, double pz,
            float[] sources, int count) {
        assertEquals(referenceFractional(px, py, pz, sources, count),
                FacetLightCache.fractionalDynamicLevel(px, py, pz, sources, count), 0.0D);
    }

    @Test
    void emptyAndSingleSourceSetsMatchTheOldLoop() {
        assertSameFractional(0.5, 64.5, -2.5, new float[0], 0);
        assertSameFractional(0.5, 64.5, -2.5, new float[]{0.5F, 64.5F, -2.5F, 15.0F}, 1);
        assertSameFractional(0.5, 64.5, -2.5, new float[]{40.5F, 64.5F, -2.5F, 15.0F}, 1);
    }

    @Test
    void boundaryContributionsEqualToBestMatchTheOldLoop() {
        // Level 10 five blocks away contributes exactly 5; level 12 seven away also
        // contributes exactly 5 and must not displace it, in either order. A level-10
        // source exactly at its reach contributes exactly 0.
        float[] nearThenBoundary = {5.0F, 0.0F, 0.0F, 10.0F, 7.0F, 0.0F, 0.0F, 12.0F};
        float[] boundaryThenNear = {7.0F, 0.0F, 0.0F, 12.0F, 5.0F, 0.0F, 0.0F, 10.0F};
        assertSameFractional(0.0, 0.0, 0.0, nearThenBoundary, 2);
        assertSameFractional(0.0, 0.0, 0.0, boundaryThenNear, 2);
        assertSameFractional(0.0, 0.0, 0.0, new float[]{10.0F, 0.0F, 0.0F, 10.0F}, 1);
        assertEquals(5.0D, FacetLightCache.fractionalDynamicLevel(
                0.0, 0.0, 0.0, nearThenBoundary, 2), 0.0D);
    }

    @Test
    void nanNegativeAndInfiniteLevelsMatchTheOldLoop() {
        float[] sources = {
                1.0F, 0.0F, 0.0F, Float.NaN,
                1.0F, 0.0F, 0.0F, -5.0F,
                Float.NaN, 0.0F, 0.0F, 15.0F,
                3.0F, 0.0F, 0.0F, 10.0F,
                100.0F, 0.0F, 0.0F, Float.POSITIVE_INFINITY,
        };
        assertSameFractional(0.0, 0.0, 0.0, sources, 5);
        // The infinite source wins over the level-10 source's contribution of 7:
        // in the old loop its contribution is Inf - 100 = Inf, so the pinned
        // value is +Inf, not 7 (the finite sources alone would give 7).
        assertEquals(Double.POSITIVE_INFINITY, FacetLightCache.fractionalDynamicLevel(
                0.0, 0.0, 0.0, sources, 5), 0.0D);
    }

    @Test
    void fullSnapshotAndRandomisedSetsMatchTheOldLoop() {
        Random random = new Random(0xFACE7L);
        for (int trial = 0; trial < 200; trial++) {
            int count = trial == 0 ? 64 : random.nextInt(65);
            float[] sources = new float[count * 4];
            for (int i = 0; i < count; i++) {
                sources[i * 4] = (random.nextFloat() - 0.5F) * 80.0F;
                sources[i * 4 + 1] = 64.0F + (random.nextFloat() - 0.5F) * 32.0F;
                sources[i * 4 + 2] = (random.nextFloat() - 0.5F) * 80.0F;
                // Levels past the vanilla ceiling and below zero included: the skip must
                // stay exact for whatever the gather could hand over.
                sources[i * 4 + 3] = (random.nextFloat() - 0.1F) * 20.0F;
            }
            assertSameFractional(0.5, 64.5, -2.5, sources, count);
        }
    }

    @Test
    void maxBlockLightIsUnchangedByAnySource() {
        // The funnel's new ceiling early-out rests on this: at block 15 the max-only
        // raise is the identity, whatever the snapshot holds.
        int value = (9 << 20) | (15 << 4);
        float[] sources = {0.5F, 0.5F, 0.5F, 15.0F, 1.5F, 0.5F, 0.5F, 15.0F};
        assertEquals(value, FacetLightCache.raiseCombinedLight(value, 0, 0, 0, sources, 2));
    }

    @Test
    void entityBrightnessWithFarAndBoundarySourcesIsUnchanged() {
        float[] table = new float[16];
        for (int i = 0; i < 16; i++) {
            table[i] = i / 15.0F;
        }
        // Contribution exactly 5 (level 12, seven away) over a vanilla level 4:
        // brightness lands on table[5]; a far level-15 source changes nothing.
        float[] sources = {7.0F, 0.0F, 0.0F, 12.0F, 100.0F, 0.0F, 0.0F, 15.0F};
        assertEquals(table[5], FacetLightCache.raiseEntityBrightnessFractional(
                table[4], table, 0.0, 0.0, 0.0, sources, 2), 0.0F);
        assertEquals(table[4], FacetLightCache.raiseEntityBrightnessFractional(
                table[4], table, 0.0, 0.0, 0.0,
                new float[]{100.0F, 0.0F, 0.0F, 15.0F}, 1), 0.0F);
    }
}
