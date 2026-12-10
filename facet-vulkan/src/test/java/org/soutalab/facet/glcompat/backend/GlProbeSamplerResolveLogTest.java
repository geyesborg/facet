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
 * The sampler-resolution readout (q-facet-v040-1084): the whitening split's one
 * branch bit - sink texture or guest name at unit 0 - is read from these lines,
 * so the bound, the single cap marker, and the disarmed silence are pinned the
 * same way the draw-UV readout pins them: a total equal to the bound must read
 * as "capped", never as "exactly that many draws", and a disarmed log must
 * neither print nor mark, so an unarmed leg's empty readout is never mistaken
 * for evidence about the branch.
 */
final class GlProbeSamplerResolveLogTest {

    @AfterEach
    void disarm() {
        GlProbeSamplerResolveLog.setEnabledForTest(false);
        GlProbeSamplerResolveLog.resetForTest();
    }

    @Test
    void defaultBoundIs512() {
        assertEquals(512, GlProbeSamplerResolveLog.DEFAULT_MAX_LINES,
                "the default bound matches the draw-UV readout's");
        assertEquals(GlProbeSamplerResolveLog.DEFAULT_MAX_LINES, GlProbeSamplerResolveLog.MAX_LINES,
                "with the limit token unset the bound resolves to the default");
    }

    @Test
    void linesStopAtTheBoundAndTheCapIsMarkedOnce() {
        GlProbeSamplerResolveLog.resetForTest();
        GlProbeSamplerResolveLog.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int i = 0; i < GlProbeSamplerResolveLog.MAX_LINES + 3; i++) {
                GlProbeSamplerResolveLog.drawLine("unit=0 guest=116 sink=0 resolved=116");
            }
        });

        assertEquals(GlProbeSamplerResolveLog.MAX_LINES, GlProbeSamplerResolveLog.linesForTest(),
                "lines stop at the bound, however many draws submit");
        assertEquals(3, GlProbeSamplerResolveLog.suppressedForTest(),
                "the draws past the bound are counted as suppressed");
        assertTrue(GlProbeSamplerResolveLog.capMarkedForTest(), "the cap was marked");
        assertEquals(1, occurrences(out, "FACET_SAMPLER_RESOLVE_CAP limit=" + GlProbeSamplerResolveLog.MAX_LINES),
                "exactly one cap marker line is printed, however many lines were suppressed: " + out);
        assertEquals(GlProbeSamplerResolveLog.MAX_LINES, occurrences(out, "FACET_SAMPLER_RESOLVE unit=0"),
                "every line up to the bound is printed");
    }

    @Test
    void aRunUnderTheBoundPrintsNoMarker() {
        GlProbeSamplerResolveLog.resetForTest();
        GlProbeSamplerResolveLog.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int i = 0; i < 10; i++) {
                GlProbeSamplerResolveLog.drawLine("unit=0 guest=116 sink=0 resolved=116");
            }
        });

        assertEquals(10, GlProbeSamplerResolveLog.linesForTest());
        assertEquals(0, GlProbeSamplerResolveLog.suppressedForTest());
        assertFalse(GlProbeSamplerResolveLog.capMarkedForTest(), "no suppression, no marker");
        assertEquals(0, occurrences(out, "FACET_SAMPLER_RESOLVE_CAP"),
                "a total under the bound is not reported as capped");
    }

    @Test
    void disarmedLogPrintsAndMarksNothing() {
        GlProbeSamplerResolveLog.resetForTest();
        GlProbeSamplerResolveLog.setEnabledForTest(false);

        String out = captureStdout(() -> GlProbeSamplerResolveLog.drawLine("unit=0 guest=116 sink=0 resolved=116"));

        assertEquals(0, GlProbeSamplerResolveLog.linesForTest());
        assertEquals(0, GlProbeSamplerResolveLog.suppressedForTest());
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
