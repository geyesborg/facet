package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The fn census summary split out of {@link DirectGlCaptureEntry} into
 * {@link DirectGlCaptureCensus} (issue #449): the line lists the called rows
 * most-called first, skips rows with no arrivals, and caps the names at 24.
 * These tests execute the production method on synthetic rows and judge by
 * the returned string.
 */
final class DirectGlCaptureCensusFnTest {

    private static GlFn row(String name, long calls) {
        GlFn fn = new GlFn(name, (byte) 0, new byte[0], 0);
        fn.calls = calls;
        return fn;
    }

    @Test
    void ordersByCallsDescendingAndSkipsUncalledRows() {
        List<GlFn> table = List.of(row("glA", 3), row("glB", 0), row("glC", 10), row("glD", 1));
        assertEquals("fn=[glC=10 glA=3 glD=1]", DirectGlCaptureCensus.fnCensusSummary(table));
    }

    @Test
    void emptyAndAllZeroTablesRenderAnEmptyCensus() {
        assertEquals("fn=[]", DirectGlCaptureCensus.fnCensusSummary(List.of()));
        assertEquals("fn=[]", DirectGlCaptureCensus.fnCensusSummary(List.of(row("glA", 0))));
    }

    @Test
    void capsTheNamesAtTwentyFour() {
        List<GlFn> table = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            table.add(row("gl" + i, 100 - i));
        }
        String line = DirectGlCaptureCensus.fnCensusSummary(table);
        assertTrue(line.startsWith("fn=[gl0=100 gl1=99 "), line);
        assertEquals(24, line.substring("fn=[".length()).chars().filter(c -> c == '=').count(), line);
        assertTrue(line.contains("gl23=77"), line);
        assertTrue(!line.contains("gl24="), line);
    }
}
