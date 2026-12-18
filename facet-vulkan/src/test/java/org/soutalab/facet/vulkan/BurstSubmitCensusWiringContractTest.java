package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Wiring pins for the issue #1878 burst census. The census's behaviour is
 * executed by {@link BurstSubmitCensusTest}; what this test pins is the
 * code's shape itself, which is the contract here (per AGENTS.md): the
 * submit path has no device-free seat, so the wiring - {@code submitBatch}
 * noting every batch into the census, the failed-batch path noting the
 * device loss - can only be pinned structurally. It also pins the
 * restraint the re-plan adopted: the census class builds no per-submit
 * detail string, so the submit path gains no second formatting pass.
 */
class BurstSubmitCensusWiringContractTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";
    private static final String CENSUS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BurstSubmitCensus.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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

    @Test
    void submitBatchNotesEveryBatchIntoTheCensus() throws IOException {
        String context = read(CONTEXT);
        assertTrue(context.contains("burstSubmitCensus.noteBatch"),
                "submitBatch must note every batch into the burst census");
        assertTrue(context.contains("burstTimelineAllocated"),
                "the census timeline count must come from the allocation point in submitBatch");
    }

    @Test
    void failedBatchPathNotesTheDeviceLoss() throws IOException {
        String context = read(CONTEXT);
        assertTrue(context.contains("burstSubmitCensus.noteDeviceLost"),
                "abandonFailedBatch must emit the burst census on the device-lost path");
    }

    @Test
    void censusBuildsNoPerSubmitDetailString() throws IOException {
        String census = read(CENSUS);
        assertFalse(census.contains("formatBatchSubmitDetail"),
                "the census must stay counters-only and never build the per-submit detail string");
        assertFalse(census.contains("StringBuilder"),
                "the census formats only at window close / device loss, never per submit");
    }
}
