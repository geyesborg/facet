package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vanilla fast path's per-gate refusal counters, pinned by source reading in the house
 * style (see {@link FastPathFrameStatsWiringTest}): the take test itself only runs against a
 * live frame a device-less test cannot drive, so the wiring is what a test can hold.
 * <p>
 * The q-facet-v040-0982 leg read {@code fastPathAppended=0} and {@code fastPathRefused=0}
 * over ~14k frames with the probe on: every offer died in the take test, but the test's gates
 * counted nothing (only {@code VanillaLane2FastPath.append()} counted its own refusals), so
 * the leg could not name the gate. The promotion counts each take-test refusal at its own
 * seat ({@code FP_GATE_*}), lends the totals out beside the appended/refused totals, and the
 * report prints the per-window deltas under {@code fastPathGateRefusals} - the readout the
 * next leg uses to name the interference seat before any gate is redesigned.
 */
class FastPathGateRefusalWiringTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String REPORT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameStatsReport.java";

    @Test
    @DisplayName("every take-test refusal seat counts its own refusal")
    void takeTestCountsEachGate() throws IOException {
        String recorder = read(RECORDER);
        String[] seats = {
                "FP_GATE_REPLAYING", "FP_GATE_FONT_PENDING", "FP_GATE_TARGET_NOT_MAIN",
                "FP_GATE_GPU_STALLED", "FP_GATE_CAPTURE_ACTIVE", "FP_GATE_SHADOW_SWEEP",
                "FP_GATE_FORMAT_OR_MODE", "FP_GATE_RING_UNAVAILABLE", "FP_GATE_TEXTURE_REGISTRY",
                "FP_GATE_TEXTURE_MIRROR", "FP_GATE_PREPARE_REFUSED", "FP_GATE_COLOR_MIRROR",
                "FP_GATE_APPEND_REFUSED"};
        for (String seat : seats) {
            assertTrue(recorder.contains("facet$noteFastPathGateRefusal(" + seat + ")"),
                    "the take test counts a refusal at seat " + seat);
        }
        assertTrue(recorder.contains("long[] vanillaFastPathGateRefusals()"),
                "the recorder lends the per-gate totals out for the frame-stats report");
        assertTrue(recorder.contains("return this.fastPathGateRefusals.clone();"),
                "the gate accessor hands out a snapshot, not the live array");
    }

    @Test
    @DisplayName("the report prints per-window gate deltas under fastPathGateRefusals")
    void reportPrintsGateDeltas() throws IOException {
        String report = read(REPORT);
        assertTrue(report.contains("funnel.vanillaFastPathGateRefusals()"),
                "the report reads the per-gate totals from the recorder");
        assertTrue(report.contains("Lane2ImmediateRecorder.FAST_PATH_GATE_NAMES[gate]"),
                "the report names each seat from the recorder's own name table");
        assertTrue(report.contains("\\\" fastPathGateRefusals=\\\" + fastPathGateRefusalsDelta"),
                "the FACET_FRAME_STATS line carries the fastPathGateRefusals key");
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
