package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of the plain frames' p95 bracket split ({@code FACET_FRAME_TICK_PLAIN_P95} and the
 * warm-window summary the validation fixture carries into {@code facet-validation.json}).
 * <p>
 * What these tests prove: the aggregation takes the plain population only, reports every bracket
 * column (frame, top-level and inside, in the percentile rows' own order) with no filter, and reads
 * the p95 at the {@code count * 95 / 100} rank the block's plain p79 uses. They prove nothing about a
 * measured frame: the rows here are synthetic, and a green test is not evidence about any seat.
 */
class FramePassTimingsPlainP95Test {

    /** Builds {@code frames} percentile rows whose column 0 (frame) is {@code frameMicros} per row. */
    private static long[][] rows(int frames, boolean[] isTick, long frameMicros) {
        long[][] rows = new long[frames][];
        for (int i = 0; i < frames; i++) {
            rows[i] = new long[256];
            rows[i][0] = frameMicros * 1000L;
        }
        return rows;
    }

    @Test
    void plainP95CoversEveryBracketAndSkipsTickFrames() {
        boolean[] isTick = {true, false, false, false, false};
        long[][] rows = rows(5, isTick, 0L);
        // Tick frame carries a huge frame value; the plain p95 must not see it.
        rows[0][0] = 999_000_000L;
        for (int i = 1; i < 5; i++) {
            rows[i][0] = (long) i * 10_000_000L;
        }
        String body = FramePassTimings.plainP95Body(rows, isTick, 5);
        assertTrue(body.startsWith("plainFrames=4"), body);
        // Plain values are 10/20/30/40 ms; rank 4 * 95 / 100 = 3 -> 40 ms = 40000 us.
        assertTrue(body.contains(" frame=40000"), body);
        // Every column is printed, including zero-valued inside brackets (no filter).
        assertTrue(body.contains(" world=0"), body);
        assertTrue(body.contains(" gui=0"), body);
    }

    @Test
    void plainP95OfEmptyPopulationIsUnmeasured() {
        boolean[] isTick = {true, true};
        long[][] rows = rows(2, isTick, 5L);
        assertEquals("plainFrames=0 (us; plain p95, all brackets) unmeasured",
                FramePassTimings.plainP95Body(rows, isTick, 2));
    }
}
