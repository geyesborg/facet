package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The Lane 3 per-draw UV readout (glprobe evolution stage 1, design section 4.2):
 * the line bound is a property with the pre-property bound as its default, and the
 * first line the bound suppresses prints exactly one cap marker - the stage-0 proof
 * run produced exactly {@code 512} lines, the bound's own value, and with no marker
 * "the cap was reached" and "there were exactly that many draws" were the same
 * readout. These tests pin the default, the bound, the single marker, and that a
 * disarmed log neither prints nor marks.
 */
final class GlProbeDrawUvLogTest {

    @AfterEach
    void disarm() {
        GlProbeDrawUvLog.setEnabledForTest(false);
        GlProbeDrawUvLog.resetForTest();
    }

    @Test
    void defaultBoundIsThePrePropertyBound() {
        assertEquals(512, GlProbeDrawUvLog.DEFAULT_MAX_LINES,
                "the default is the bound every run before the property existed was capped by");
        assertEquals(GlProbeDrawUvLog.DEFAULT_MAX_LINES, GlProbeDrawUvLog.MAX_LINES,
                "with the property unset the bound resolves to the default");
    }

    @Test
    void linesStopAtTheBoundAndTheCapIsMarkedOnce() {
        GlProbeDrawUvLog.resetForTest();
        GlProbeDrawUvLog.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int i = 0; i < GlProbeDrawUvLog.MAX_LINES + 3; i++) {
                GlProbeDrawUvLog.drawLine("vao=2 prog=18 bind0=118");
            }
        });

        assertEquals(GlProbeDrawUvLog.MAX_LINES, GlProbeDrawUvLog.linesForTest(),
                "lines stop at the bound, however many draws submit");
        assertEquals(3, GlProbeDrawUvLog.suppressedForTest(),
                "the draws past the bound are counted as suppressed");
        assertTrue(GlProbeDrawUvLog.capMarkedForTest(), "the cap was marked");
        assertEquals(1, occurrences(out, "FACET_GLPROBE_DRAW_UV_CAP limit=" + GlProbeDrawUvLog.MAX_LINES),
                "exactly one cap marker line is printed, however many lines were suppressed: " + out);
        assertEquals(GlProbeDrawUvLog.MAX_LINES, occurrences(out, "FACET_GLPROBE_DRAW_UV vao=2"),
                "every line up to the bound is printed");
    }

    @Test
    void aRunUnderTheBoundPrintsNoMarker() {
        GlProbeDrawUvLog.resetForTest();
        GlProbeDrawUvLog.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int i = 0; i < 10; i++) {
                GlProbeDrawUvLog.drawLine("vao=1 prog=12 bind0=13");
            }
        });

        assertEquals(10, GlProbeDrawUvLog.linesForTest());
        assertEquals(0, GlProbeDrawUvLog.suppressedForTest());
        assertFalse(GlProbeDrawUvLog.capMarkedForTest(), "no suppression, no marker");
        assertEquals(0, occurrences(out, "FACET_GLPROBE_DRAW_UV_CAP"),
                "a total under the bound is not reported as capped");
    }

    @Test
    void disarmedLogPrintsAndMarksNothing() {
        GlProbeDrawUvLog.resetForTest();
        GlProbeDrawUvLog.setEnabledForTest(false);

        String out = captureStdout(() -> GlProbeDrawUvLog.drawLine("vao=2 prog=18 bind0=118"));

        assertEquals(0, GlProbeDrawUvLog.linesForTest());
        assertEquals(0, GlProbeDrawUvLog.suppressedForTest());
        assertTrue(out.isEmpty(), "a disarmed log is silent: " + out);
    }

    // -- helpers ----------------------------------------------------------------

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
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }
}
