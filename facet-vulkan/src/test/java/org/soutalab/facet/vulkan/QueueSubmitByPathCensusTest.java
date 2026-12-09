package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-0967: the queueSubmitByPath census (SUBMIT-CENSUS-0963 section 4-1) must attribute every
 * vkQueueSubmit to a path - endCommands by caller label, submitWithSemaphores by overload form,
 * and the raw sites that bypass the counted paths - instead of leaving one undifferentiated total.
 */
class QueueSubmitByPathCensusTest {

    @Test
    void endCommandsLabelsAreCountedAndSummarised() {
        VulkanContext.noteQueueSubmitEndCommands("texture-copy");
        VulkanContext.noteQueueSubmitEndCommands("texture-copy");
        VulkanContext.noteQueueSubmitEndCommands("buffer-readback");
        VulkanContext.noteQueueSubmitEndCommands(null);

        String summary = VulkanContext.queueSubmitByPathSummary();
        assertTrue(summary.contains("texture-copy=2"), summary);
        assertTrue(summary.contains("buffer-readback=1"), summary);
        assertTrue(summary.contains("unlabelled=1"), summary);
    }

    @Test
    void summaryNamesEveryPath() {
        String summary = VulkanContext.queueSubmitByPathSummary();
        assertTrue(summary.contains("endCommands{"), summary);
        assertTrue(summary.contains("semaphoreScalar="), summary);
        assertTrue(summary.contains("semaphoreArray="), summary);
        assertTrue(summary.contains("batchedDeferred="), summary);
        assertTrue(summary.contains("rawPresent="), summary);
        assertTrue(summary.contains("rawBorrowDrain="), summary);
        assertTrue(summary.contains("rawAsyncCompute="), summary);
        assertTrue(summary.contains("rawPackOneShot="), summary);
    }

    @Test
    void uploadSummaryCarriesTheCensus() throws Exception {
        // uploadBatchSummary needs a live context, so the wiring is checked on the source level:
        // the run-end line is built from uploadBatchSummary, and it must embed queueSubmitByPath.
        String source = java.nio.file.Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java"));
        assertTrue(source.contains("queueSubmitByPath=[\" + queueSubmitByPathSummary() + \"]"), "wiring");
    }

    private static java.nio.file.Path findRepoFile(String repoRelative) {
        java.nio.file.Path direct = java.nio.file.Paths.get(repoRelative);
        if (java.nio.file.Files.exists(direct)) {
            return direct;
        }
        java.nio.file.Path fromModule = java.nio.file.Paths.get("..").resolve(repoRelative);
        if (java.nio.file.Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }
}
