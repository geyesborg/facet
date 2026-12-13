package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The sampling-resolution trace (#1646): the panorama seat lives on the
 * registry's bare-name doors, so the trace's bound, its single cap marker and
 * its disarmed silence are pinned the way the sampler-resolve readout pins
 * them - a total equal to the bound must read as "capped", never as "exactly
 * that many resolutions", and a disarmed run must print nothing, so an
 * unarmed leg's empty readout is never mistaken for evidence about the doors.
 * The lines are judged through the production {@code trace} entry point with
 * a {@code null} resolution (a miss), which is one of the two shapes the
 * doors emit; the hit shape differs only in the identity fields it formats
 * from the answered texture.
 */
final class SamplingResolveTraceTest {

    @AfterEach
    void disarm() {
        SamplingResolveTrace.setEnabledForTest(false);
        SamplingResolveTrace.resetForTest();
    }

    @Test
    void defaultBoundIs512() {
        assertEquals(512, SamplingResolveTrace.DEFAULT_MAX_LINES);
        assertEquals(SamplingResolveTrace.DEFAULT_MAX_LINES, SamplingResolveTrace.MAX_LINES,
                "with the limit token unset the bound resolves to the default");
    }

    @Test
    void linesStopAtTheBoundAndTheCapIsMarkedOnce() {
        SamplingResolveTrace.resetForTest();
        SamplingResolveTrace.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int i = 0; i < SamplingResolveTrace.MAX_LINES + 3; i++) {
                SamplingResolveTrace.trace("existing", 1646, null, "capture");
            }
        });

        assertEquals(SamplingResolveTrace.MAX_LINES, SamplingResolveTrace.linesForTest(),
                "lines stop at the bound, however many resolutions occur");
        assertEquals(3, SamplingResolveTrace.suppressedForTest(),
                "the resolutions past the bound are counted as suppressed");
        assertTrue(SamplingResolveTrace.capMarkedForTest(), "the cap was marked");
        assertEquals(1, occurrences(out, "FACET_SAMPLING_RESOLVE_CAP limit=" + SamplingResolveTrace.MAX_LINES),
                "exactly one cap marker line is printed: " + out);
        assertEquals(SamplingResolveTrace.MAX_LINES, occurrences(out, "FACET_SAMPLING_RESOLVE door=existing"),
                "every line up to the bound is printed");
    }

    @Test
    void aMissLineCarriesTheDoorTheNameAndTheFiledSource() {
        SamplingResolveTrace.resetForTest();
        SamplingResolveTrace.setEnabledForTest(true);

        String out = captureStdout(() ->
                SamplingResolveTrace.trace("get-hit", 208, null, "announced-int[]"));

        assertTrue(out.contains("FACET_SAMPLING_RESOLVE door=get-hit name=208 img=none view=none"
                        + " sampler=none serial=-1 size=none source=announced-int[]"),
                "the line names the door, the bare name asked and the source filed for it: " + out);
    }

    @Test
    void anUnfiledNameReadsUnfiledNotEmpty() {
        SamplingResolveTrace.resetForTest();
        SamplingResolveTrace.setEnabledForTest(true);

        String out = captureStdout(() ->
                SamplingResolveTrace.trace("existing", 7, null, null));

        assertTrue(out.contains("source=unfiled"),
                "a name nothing was filed under is stated, not left blank: " + out);
    }

    @Test
    void disarmedTracePrintsAndMarksNothing() {
        SamplingResolveTrace.resetForTest();
        SamplingResolveTrace.setEnabledForTest(false);

        String out = captureStdout(() -> {
            for (int i = 0; i < SamplingResolveTrace.MAX_LINES + 3; i++) {
                SamplingResolveTrace.trace("blitInto", 99, null, "capture");
            }
        });

        assertEquals(0, SamplingResolveTrace.linesForTest());
        assertEquals(0, SamplingResolveTrace.suppressedForTest());
        assertFalse(SamplingResolveTrace.capMarkedForTest(), "no lines, no marker");
        assertEquals("", out, "a disarmed trace is silent");
    }

    private static String captureStdout(Runnable body) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            body.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + needle.length();
        }
    }
}
