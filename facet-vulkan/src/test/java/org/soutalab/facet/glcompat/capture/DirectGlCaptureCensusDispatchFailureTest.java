package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * The dispatch-failure census split out of {@link DirectGlCaptureEntry} into
 * {@link DirectGlCaptureCensus} (issue #449): noting a failure counts it in
 * the total and under its name, and the summary reports that total. These
 * tests execute the production method and judge by the census state and the
 * returned summary line. The probe name is unique to this test, so the
 * per-name count is exact regardless of failures other tests recorded.
 */
final class DirectGlCaptureCensusDispatchFailureTest {

    private static final String PROBE = "glDispatchFailureCensusProbe";
    private static final String SUMMARY_PROBE = "glDispatchFailureSummaryProbe";

    private static AtomicLong totalField() throws Exception {
        var f = DirectGlCaptureCensus.class.getDeclaredField("DISPATCH_FAILURES");
        f.setAccessible(true);
        return (AtomicLong) f.get(null);
    }

    private static long failuresFor(String name) throws Exception {
        var f = DirectGlCaptureCensus.class.getDeclaredField("DISPATCH_FAILURES_BY_NAME");
        f.setAccessible(true);
        Map<?, ?> byName = (Map<?, ?>) f.get(null);
        Object counter = byName.get(name);
        return counter == null ? 0L : ((AtomicLong) counter).get();
    }

    @Test
    void notingAFailureCountsItInTheTotalAndUnderItsName() throws Exception {
        long totalBefore = totalField().get();
        assertEquals(0L, failuresFor(PROBE));

        DirectGlCaptureCensus.noteDispatchFailure(PROBE, new IllegalStateException("probe"));
        DirectGlCaptureCensus.noteDispatchFailure(PROBE, new IllegalStateException("probe"));
        DirectGlCaptureCensus.noteDispatchFailure(PROBE, new IllegalStateException("probe"));

        assertEquals(3L, failuresFor(PROBE));
        assertEquals(totalBefore + 3L, totalField().get());
    }

    @Test
    void summaryReportsTheRecordedTotal() throws Exception {
        DirectGlCaptureCensus.noteDispatchFailure(SUMMARY_PROBE, new IllegalStateException("probe"));
        long total = totalField().get();
        String line = DirectGlCaptureCensus.dispatchFailureSummary();
        assertTrue(line.startsWith("dispatchFailures=" + total + " top=["), line);
        assertTrue(line.endsWith("]"), line);
    }
}
