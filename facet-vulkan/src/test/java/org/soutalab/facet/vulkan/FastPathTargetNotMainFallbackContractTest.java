package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The adjudication of q-facet-v040-0994, pinned as a contract (lane facet-h1gate-1210,
 * record ~/workspace/night-queue/H1GATE-0994-ADJUDICATION-2026-12-10.md).
 * <p>
 * The GATEREAD-0994 leg (agera HD 620, terrain, vanilla) read zero take-test gate
 * refusals across all 18 steady windows (fastPathAppended total 11,574, fastPathRefused
 * zero everywhere). The only nameable refusals sat in the single cold window:
 * targetNotMain=187 (98.4% of all refusals) and replaying=3.
 * <p>
 * targetNotMain is a by-design fallback seat, not a defect: the fast path's
 * StateSnapshot fixes the main target's identity and viewport at offer time and the
 * executor drains into the main target at world/GUI end, so an offer aimed at a
 * non-main target (an offscreen FBO during the load/menu phase that fills the cold
 * window) cannot be taken. The refusal costs only the foregone fast-path saving on
 * those batches in one transient window; the batch is drawn correctly by the recorder
 * path the submit seat falls through to. Steady-state cost is zero, so there is no
 * gate correction to make on the HD side - this test pins that semantics so a future
 * reader of the counter does not re-open the seat as a defect.
 */
class FastPathTargetNotMainFallbackContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    @Test
    @DisplayName("targetNotMain refusal is counted at its seat and returns false from the take test")
    void targetNotMainIsARefusalSeat() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("if (!this.targetRegistry.currentIsMain())"),
                "the take test refuses offers whose target is not the main target");
        assertTrue(recorder.contains("facet$noteFastPathGateRefusal(FP_GATE_TARGET_NOT_MAIN);"),
                "the non-main refusal is counted at the targetNotMain seat");
    }

    @Test
    @DisplayName("a take-test refusal falls through to the recorder path at the submit seat")
    void refusalFallsBackToRecorderPath() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("if (facet$tryVanillaFastPath(vertexStride, formatId, vertexAddress, vertexCount, drawMode))"),
                "the submit seat offers every batch to the fast path first");
        assertTrue(recorder.contains("boolean accepted = submitGeometryBatch(vertexFormat, vertexStride,"),
                "a batch the fast path refuses is submitted to the recorder path, not dropped");
    }

    @Test
    @DisplayName("replaying is likewise a counted refusal seat, not a silent skip")
    void replayingIsARefusalSeat() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("facet$noteFastPathGateRefusal(FP_GATE_REPLAYING);"),
                "the replaying refusal (3 in the cold window) is counted at its own seat");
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
