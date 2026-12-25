package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.Counters;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.SkipReason;

/**
 * The unconsumed accessors sum the skipped tables with a plain loop instead
 * of a stream pipeline (per-frame verification summary, a handful of skip
 * reasons). The reading is unchanged: empty tables sum to zero, every reason
 * counts, overflow wraps exactly as the stream sum did, and a null count
 * still fails on unboxing.
 */
class Lane2CaptureLedgerUnconsumedSumContractTest {

    private static Counters counters(
            Map<SkipReason, Long> skippedMain, Map<SkipReason, Long> skippedShadow) {
        return new Counters(0, Map.of(), Map.of(), Map.of(),
                3, 1, skippedMain, skippedShadow,
                0, 0, 0, 0, 10, 0, 4);
    }

    @Test
    void emptySkippedTablesSumToZero() {
        Counters counters = counters(new LinkedHashMap<>(), new LinkedHashMap<>());
        assertEquals(7L, counters.unconsumedMain());
        assertEquals(3L, counters.unconsumedShadow());
    }

    @Test
    void everySkipReasonCountsInBothViews() {
        Map<SkipReason, Long> skippedMain = new LinkedHashMap<>();
        long mainTotal = 0L;
        long value = 1L;
        for (SkipReason reason : SkipReason.values()) {
            skippedMain.put(reason, value);
            mainTotal += value;
            value *= 2L;
        }
        Map<SkipReason, Long> skippedShadow = new LinkedHashMap<>();
        skippedShadow.put(SkipReason.NO_PROGRAM, 2L);
        skippedShadow.put(SkipReason.DISTANCE_CULLED, 1L);

        Counters counters = counters(skippedMain, skippedShadow);
        assertEquals(10L - 3L - mainTotal, counters.unconsumedMain());
        assertEquals(0L, counters.unconsumedShadow());
    }

    @Test
    void overflowWrapsAsTheStreamSumDid() {
        Map<SkipReason, Long> skippedMain = new LinkedHashMap<>();
        skippedMain.put(SkipReason.NO_PROGRAM, Long.MAX_VALUE);
        skippedMain.put(SkipReason.UNCLASSIFIED, 2L);
        // MAX_VALUE + 2 wraps to MIN_VALUE + 1; 10 - 3 - (MIN_VALUE + 1)
        // wraps back to MAX_VALUE + 7, i.e. MIN_VALUE + 6.
        assertEquals(Long.MIN_VALUE + 6L,
                counters(skippedMain, new LinkedHashMap<>()).unconsumedMain());
    }

    @Test
    void nullCountStillFailsOnUnboxing() {
        Map<SkipReason, Long> skippedMain = new LinkedHashMap<>();
        skippedMain.put(SkipReason.NO_PROGRAM, null);
        Map<SkipReason, Long> skippedShadow = new LinkedHashMap<>();
        skippedShadow.put(SkipReason.UNCLASSIFIED, null);
        Counters counters = counters(skippedMain, skippedShadow);
        assertThrows(NullPointerException.class, counters::unconsumedMain);
        assertThrows(NullPointerException.class, counters::unconsumedShadow);
    }
}
