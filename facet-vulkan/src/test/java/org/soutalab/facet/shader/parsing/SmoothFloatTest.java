package org.soutalab.facet.shader.parsing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmoothFloatTest {

    @Test
    void nonFiniteSampleDoesNotPoisonAccumulator() {
        SmoothFloat smooth = new SmoothFloat();
        assertEquals(1.0f, smooth.updateAndGet(1.0f, 1.0f, 1.0f));
        assertEquals(1.0f, smooth.updateAndGet(Float.NaN, 1.0f, 1.0f),
                "NaN sample must be skipped, holding the last finite value");
        assertEquals(1.0f, smooth.updateAndGet(Float.POSITIVE_INFINITY, 1.0f, 1.0f),
                "Infinite sample must be skipped, holding the last finite value");
        assertEquals(1.0f, smooth.updateAndGet(Float.NEGATIVE_INFINITY, 1.0f, 1.0f));
        // A later finite sample still lands (zero half-life snaps).
        assertEquals(5.0f, smooth.updateAndGet(5.0f, 0.0f, 0.0f));
        assertEquals(5.0f, smooth.updateAndGet(Float.NaN, 0.0f, 0.0f),
                "NaN must not poison even on the snap path");
        float recovered = smooth.updateAndGet(3.0f, 1.0f, 1.0f);
        assertTrue(Float.isFinite(recovered) && recovered >= 3.0f && recovered <= 5.0f,
                "Finite samples after a non-finite one must smooth normally, got " + recovered);
    }

    @Test
    void nonFiniteFirstSampleDoesNotLatch() {
        SmoothFloat smooth = new SmoothFloat();
        assertTrue(Float.isNaN(smooth.updateAndGet(Float.NaN, 1.0f, 1.0f)),
                "Before any finite sample there is nothing to hold");
        assertEquals(Float.POSITIVE_INFINITY, smooth.updateAndGet(Float.POSITIVE_INFINITY, 1.0f, 1.0f));
        assertEquals(2.0f, smooth.updateAndGet(2.0f, 1.0f, 1.0f),
                "First finite sample initialises instead of lerping from NaN/Infinity");
        assertEquals(2.0f, smooth.updateAndGet(Float.NaN, 1.0f, 1.0f));
    }

    @Test
    void finiteSequenceBehavesAsBefore() {
        SmoothFloat smooth = new SmoothFloat();
        assertEquals(1.0f, smooth.updateAndGet(1.0f, 1.0f, 1.0f),
                "First finite sample is returned unsmoothed");
        assertEquals(5.0f, smooth.updateAndGet(5.0f, 0.0f, 0.0f),
                "Zero half-life still snaps to the sample");
        assertEquals(2.0f, smooth.updateAndGet(2.0f, -1.0f, -1.0f),
                "Negative half-life still snaps to the sample");
        float smoothed = smooth.updateAndGet(4.0f, 1.0f, 1.0f);
        assertTrue(Float.isFinite(smoothed) && smoothed >= 2.0f && smoothed <= 4.0f,
                "Ordinary smoothing moves toward the sample without overshooting, got " + smoothed);
    }
}
