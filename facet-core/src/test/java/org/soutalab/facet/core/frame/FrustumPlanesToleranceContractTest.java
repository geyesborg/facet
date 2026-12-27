package org.soutalab.facet.core.frame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrustumPlanesToleranceContractTest {

    private static FrustumPlanes planesWith(int index, float value) {
        float[] coefficients = new float[FrustumPlanes.FLOAT_COUNT];
        coefficients[0] = 1.0f;
        coefficients[3] = -1.0f;
        coefficients[index] = value;
        // adopting, not of: of() degrades a non-finite coefficient to the
        // permissive frustum, while adopting is the documented no-scan
        // ownership-transfer seat whose storage can hold one.
        return FrustumPlanes.adopting(coefficients);
    }

    @Test
    void aNonFiniteCoefficientIsNeverWithinTolerance() {
        FrustumPlanes finite = planesWith(0, 1.0f);
        for (float value : new float[]{Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            for (int index = 0; index < FrustumPlanes.FLOAT_COUNT; index++) {
                FrustumPlanes nonFinite = planesWith(index, value);
                assertFalse(finite.planesWithinTolerance(nonFinite, 0.00025f, 0.10f),
                        "value " + value + " at " + index);
                assertFalse(nonFinite.planesWithinTolerance(finite, 0.00025f, 0.10f),
                        "value " + value + " at " + index);
                // Even against an identical non-finite shape, and even with
                // an unbounded tolerance: uncomparable is not within.
                assertFalse(nonFinite.planesWithinTolerance(
                        planesWith(index, value), Float.POSITIVE_INFINITY,
                        Float.POSITIVE_INFINITY),
                        "value " + value + " at " + index);
            }
        }
    }

    @Test
    void aNaNToleranceIsNeverWithinTolerance() {
        FrustumPlanes planes = planesWith(0, 1.0f);
        FrustumPlanes same = planesWith(0, 1.0f);
        assertFalse(planes.planesWithinTolerance(same, Float.NaN, 0.10f));
        assertFalse(planes.planesWithinTolerance(same, 0.00025f, Float.NaN));
    }

    @Test
    void finitePlanesCompareExactlyAsBefore() {
        FrustumPlanes planes = planesWith(0, 1.0f);
        assertTrue(planes.planesWithinTolerance(planes, 0.0f, 0.0f));
        assertTrue(planes.planesWithinTolerance(planesWith(0, 1.0f), 0.0f, 0.0f));
        assertTrue(planes.planesWithinTolerance(planesWith(0, 1.0002f), 0.00025f, 0.10f));
        assertFalse(planes.planesWithinTolerance(planesWith(0, 1.001f), 0.00025f, 0.10f));
        assertTrue(planes.planesWithinTolerance(planesWith(3, -1.05f), 0.00025f, 0.10f));
        assertFalse(planes.planesWithinTolerance(planesWith(3, -1.2f), 0.00025f, 0.10f));
        assertFalse(planes.planesWithinTolerance(planesWith(0, 1.0f), -1.0f, 0.10f));
        assertFalse(planes.planesWithinTolerance(null, 0.00025f, 0.10f));
    }
}
