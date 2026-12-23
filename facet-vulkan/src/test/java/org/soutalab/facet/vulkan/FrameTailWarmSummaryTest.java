package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The contract of the warm-window tail summary the validation fixture carries into
 * {@code facet-validation.json} as {@code frameTailWarm}.
 * <p>
 * What this test proves: the percentiles are taken over the per-frame server CPU samples at the
 * median and {@code count * 95 / 100} ranks, and the share is the samples' total against the same
 * frames' wall total. The samples here are synthetic; a green test is not evidence about any seat.
 */
class FrameTailWarmSummaryTest {

    @Test
    void summaryReportsPercentilesAndShare() {
        long[] samples = new long[20];
        long total = 0L;
        for (int i = 0; i < samples.length; i++) {
            samples[i] = (long) (i + 1) * 1_000_000L;
            total += samples[i];
        }
        // p50 rank 10 -> 11 ms; p95 rank 19 -> 20 ms; share = 210 / 420 = 50.0%.
        assertEquals("frames=20 serverCpuP50Ms=11.000 serverCpuP95Ms=20.000 serverCpuShareOfWallPct=50.0",
                FrameTailTimings.warmTailSummaryText(samples, total, 420_000_000L));
    }
}
