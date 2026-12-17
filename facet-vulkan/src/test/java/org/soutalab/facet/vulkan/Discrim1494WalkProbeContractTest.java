package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the #1494 non-borrow walk instrument (q-facet-v040-2043).
 * <p>
 * The first round (q-facet-v040-2038) excluded the owned-under-live-borrow
 * branch: the pause-open black frame reproduced while that branch was never
 * visited. This round instruments every other sampling-side path of
 * {@code PresentSwapchain.facet$transitionPublishedFrameTextures}. The
 * classification and the default-off gate execute device-free here; the
 * wiring pin is a source-shape check, allowed per AGENTS.md because the
 * walk's wiring itself is the contract (the walk is device-bound and has no
 * device-free seat).
 */
class Discrim1494WalkProbeContractTest {

    @Test
    void probeIsDefaultOffWithoutTheToken() {
        assertFalse(Discrim1494WalkProbe.enabled(),
                "discrim1494walk must stay off unless the probes token is set");
    }

    @Test
    void classifyNamesEveryNonBorrowSamplingPath() {
        assertEquals(Discrim1494WalkProbe.PATH_ATTACH_SKIP,
                Discrim1494WalkProbe.classify(true, false));
        assertEquals(Discrim1494WalkProbe.PATH_ATTACH_SKIP,
                Discrim1494WalkProbe.classify(true, true),
                "the attach skip is decided before the pair-name branch");
        assertEquals(Discrim1494WalkProbe.PATH_PAIR_SKIP,
                Discrim1494WalkProbe.classify(false, true));
        assertEquals(Discrim1494WalkProbe.PATH_NORMAL_SAMPLE,
                Discrim1494WalkProbe.classify(false, false));
    }

    @Test
    void walkRecordsEveryNonBorrowPathAndTheEarlyReturn() throws IOException {
        String presentSource = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java"))
                .replace("\r\n", "\n");
        String walk = methodSlice(presentSource,
                "void facet$transitionPublishedFrameTextures(boolean general, long attachColor, long attachDepth,\n"
                        + "            long[] attachImages) {",
                24000);
        assertTrue(walk.contains("Discrim1494WalkProbe.logWalkSkipped("),
                "a still-valid cached walk must be recorded, not silently skipped");
        assertTrue(walk.contains("Discrim1494WalkProbe.PATH_ATTACH_SKIP"),
                "the attach-skip path must be recorded");
        assertTrue(walk.contains("Discrim1494WalkProbe.PATH_PAIR_SKIP"),
                "the pair-name skip path must be recorded");
        int normal = walk.indexOf("Discrim1494WalkProbe.PATH_NORMAL_SAMPLE");
        int sampled = walk.indexOf("entryValue.ensureSampledLayout(frame.commandBuffer);");
        assertTrue(normal >= 0, "the normal sampling path must be recorded");
        assertTrue(sampled > normal,
                "the normal-path record must precede the sampling transition it describes");
        assertTrue(walk.contains("Discrim1494Probe.logBorrowBranch("),
                "the borrow branch keeps its own instrument; this probe covers the other paths");
    }

    @Test
    void exhaustedWindowKeepsBothSidesWithoutReplayingOtherSeconds() {
        var lines = new java.util.ArrayList<String>();
        var window = new Discrim1494WalkProbe.Window(1);
        window.record(0, "startup", lines::add);
        window.record(0, "old", lines::add);
        window.record(7, "lost", lines::add);
        window.record(7, "before", lines::add);
        window.select(7, "path", lines::add);
        window.select(7, "path", lines::add);
        window.record(7, "after", lines::add);
        window.record(8, "quiet", lines::add);
        assertEquals(java.util.List.of("startup",
                "[Facet] FACET_WALK_TRUNCATED kind=path before=1 second=7",
                "before eventSecond=7", "after eventSecond=7"), lines);
    }

    private static String methodSlice(String source, String signature, int window) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "signature not found: " + signature);
        return source.substring(start, Math.min(source.length(), start + window));
    }

    private static Path findRepoFile(String relative) {
        Path path = Paths.get(relative);
        if (Files.exists(path)) {
            return path;
        }
        Path parent = Paths.get("").toAbsolutePath();
        while (parent != null) {
            Path candidate = parent.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            parent = parent.getParent();
        }
        return path;
    }
}
