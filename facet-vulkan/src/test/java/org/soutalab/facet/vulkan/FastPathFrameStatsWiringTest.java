package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vanilla fast path's firing counters on the FACET_FRAME_STATS line, pinned by source
 * reading in the house style (see {@link FrameStatsRoutingWiringTest}): the report only
 * builds on a live frame boundary a device-less test cannot drive, so the wiring is what
 * a test can hold.
 * <p>
 * The counters themselves ({@code VanillaLane2FastPath.appended()} / {@code refused()})
 * existed since H1 landed and are behaviourally pinned in the fast path's own test, but
 * no readout named them: the q-0960 and q-0972 legs could not read whether the fast path
 * had fired at all and had to infer it from frame-time movement, which split by readout.
 * The promotion (q-facet-v040-0981) is read-only: the recorder lends the totals out and
 * the report prints the per-window deltas under the {@code fastPathAppended} /
 * {@code fastPathRefused} keys.
 */
class FastPathFrameStatsWiringTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String REPORT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameStatsReport.java";

    @Test
    @DisplayName("the recorder lends the fast path's totals out under the report's names")
    void recorderExposesFastPathTotals() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("long vanillaFastPathAppended()"),
                "the recorder exposes the appended total for the frame-stats report");
        assertTrue(recorder.contains("return this.vanillaFastPath.appended();"),
                "the appended accessor reads the fast path's own counter, not a shadow copy");
        assertTrue(recorder.contains("long vanillaFastPathRefused()"),
                "the recorder exposes the refused total for the frame-stats report");
        assertTrue(recorder.contains("return this.vanillaFastPath.refused();"),
                "the refused accessor reads the fast path's own counter, not a shadow copy");
    }

    @Test
    @DisplayName("the report prints per-window deltas under fastPathAppended and fastPathRefused")
    void reportPrintsFastPathDeltas() throws IOException {
        String report = read(REPORT);
        assertTrue(report.contains("funnel.vanillaFastPathAppended() - this.lastFastPathAppended"),
                "fastPathAppended is the delta over the frames the report covers");
        assertTrue(report.contains("funnel.vanillaFastPathRefused() - this.lastFastPathRefused"),
                "fastPathRefused is the delta over the frames the report covers");
        assertTrue(report.contains("\" fastPathAppended=\" + fastPathAppendedDelta"),
                "the FACET_FRAME_STATS line carries the fastPathAppended key");
        assertTrue(report.contains("\" fastPathRefused=\" + fastPathRefusedDelta"),
                "the FACET_FRAME_STATS line carries the fastPathRefused key");
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }
}
