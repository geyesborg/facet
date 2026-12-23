package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The append census accumulators and readout (PREREG facet-appendcensus-prereg-0432
 * section 0). Device-free: with no GUI bracket open every span lands in the nonGui
 * group, and with the harness {@code appendCensus} key off in the test JVM the nanos
 * stay zero while the integer counters advance - the contamination contract the
 * instrument promises speed legs.
 */
class AppendCensusTest {

    @Test
    void countersAdvanceAndResetPerWindow() {
        AppendCensus.summaryLineAndReset(1L); // drain any earlier state in this JVM
        long start = AppendCensus.start();
        AppendCensus.end(AppendCensus.APP_COPY_PLAIN, start, 8L, 256L);
        AppendCensus.endXform(AppendCensus.start(), 4L, 128L, true);
        AppendCensus.endXform(AppendCensus.start(), 4L, 128L, false);

        assertEquals(1L, AppendCensus.calls(1, AppendCensus.APP_COPY_PLAIN));
        assertEquals(2L, AppendCensus.calls(1, AppendCensus.APP_COPY_XFORM));
        assertEquals(0L, AppendCensus.nanos(1, AppendCensus.APP_COPY_PLAIN),
                "timing key off: no nanos may accumulate");

        String line = AppendCensus.summaryLineAndReset(10L);
        assertTrue(line.startsWith("[Facet] FACET_APPEND_CENSUS frames=10"), line);
        assertTrue(line.contains("nonGui["), line);
        assertTrue(line.contains("appCopyPlain=0.0ns/f(c=0.10,v=0.8,b=25.6)"), line);
        assertTrue(line.contains("(id=1,nonId=1)"), line);

        assertEquals(0L, AppendCensus.calls(1, AppendCensus.APP_COPY_PLAIN),
                "the readout resets the window accumulators");
    }
}
