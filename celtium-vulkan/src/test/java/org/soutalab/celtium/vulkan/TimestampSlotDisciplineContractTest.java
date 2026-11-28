package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The D11-a candidate E contracts: the named-timestamp slot discipline (a span opened
 * inside another span takes its own slot at begin, so both names survive the readback
 * and no ghost slot inflates the unavailable count - the K3 census defect), and the
 * frame budget's terrain GPU column definition (exactly the three Lane 1 main-layer
 * passes, 1:1 with the {@code CELTIUM_PASS_GPU} sum). The recorder seats are
 * device-bound, so the discipline itself is pinned by source contracts in the shape
 * {@code Lane1SetupInstrumentsContractTest} established; the name predicate is a pure
 * function and is exercised directly.
 */
class TimestampSlotDisciplineContractTest {

    private static final String RECORDER =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java";
    private static final String ADAPTER =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java";
    private static final String COORDINATOR =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/FrameCoordinator.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    /** The method body window starting at the given signature text. */
    private static String window(String text, String signature, int length) {
        int at = text.indexOf(signature);
        assertTrue(at >= 0, "signature not found: " + signature);
        return text.substring(at, Math.min(text.length(), at + length));
    }

    @Test
    void namedSlotIsTakenAtBeginNotAtClose() throws IOException {
        String recorder = read(RECORDER);
        String begin = window(recorder, "int celtium$beginNamedPassTimestamp()", 800);
        assertTrue(begin.contains("int slot = this.timestampSlots++;"),
                "the begin takes the slot immediately, so a nested span cannot reuse it");
        String close = window(recorder, "void celtium$closeNamedPassTimestamp(int slot, String name)", 800);
        assertFalse(close.contains("timestampSlots++"),
                "the close must not advance the count (that was the ghost-slot half of the defect)");
    }

    @Test
    void barrierNestIsGoneFromBothK3Seats() throws IOException {
        assertFalse(read(ADAPTER).contains("\"lane1_barriers\""),
                "the cull seat files S1_cull_lightgrid alone, no outer barrier nest");
        assertFalse(read(COORDINATOR).contains("\"lane1_barriers\""),
                "the HiZ seat files S3_hiz alone, no outer barrier nest");
    }

    @Test
    void terrainGpuColumnCountsExactlyTheThreeLane1Passes() {
        assertTrue(FrameCoordinator.celtium$countsTowardTerrainGpu("lane1_solid"));
        assertTrue(FrameCoordinator.celtium$countsTowardTerrainGpu("lane1_cutout"));
        assertTrue(FrameCoordinator.celtium$countsTowardTerrainGpu("lane1_translucent"));
        assertFalse(FrameCoordinator.celtium$countsTowardTerrainGpu("S1_cull_lightgrid"));
        assertFalse(FrameCoordinator.celtium$countsTowardTerrainGpu("S3_hiz"));
        assertFalse(FrameCoordinator.celtium$countsTowardTerrainGpu("lane1_barriers"));
        assertFalse(FrameCoordinator.celtium$countsTowardTerrainGpu("shadow"));
        assertFalse(FrameCoordinator.celtium$countsTowardTerrainGpu(null));
    }
}
