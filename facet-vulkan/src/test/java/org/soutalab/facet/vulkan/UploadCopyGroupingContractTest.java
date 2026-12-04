package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for D-2 (q-facet-v040-0162): {@code VulkanContext.flushUploads} must regroup the
 * pending staging copies by destination buffer before recording, instead of batching only
 * consecutive same-destination runs. Terrain section uploads interleave general/axis/aux
 * destinations per section, so consecutive-only batching recorded one {@code vkCmdCopyBuffer}
 * per column per section (48 calls for 16 sections) where one call per destination (3)
 * records the same regions. The regrouping is pinned by source shape because the mechanism
 * lives inside a device-bound method: destinations are resolved once up front, visited in
 * first-appearance order, copies within one destination keep their record order, deleted
 * destinations are still skipped and counted, and the 64-region chunk limit still applies
 * per recorded call.
 */
class UploadCopyGroupingContractTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";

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

    private static String flushUploadsBody() throws IOException {
        String source = read(CONTEXT);
        int start = source.indexOf("public void flushUploads()");
        assertTrue(start >= 0, "flushUploads must exist");
        int end = source.indexOf("public void awaitUploads()", start);
        assertTrue(end > start, "flushUploads body must be delimited by awaitUploads");
        return source.substring(start, end);
    }

    @Test
    void destinationsAreResolvedOnceUpFrontAndDeletedOnesSkipped() throws IOException {
        String body = flushUploadsBody();
        assertTrue(body.contains("destinations[i] = this.pendingUploads.get(i).target.buffer();"),
                "each pending copy's destination handle is resolved once, before recording");
        assertTrue(body.contains("this.uploadSkippedDeletedDestinations++;"),
                "a destination that resolved to VK_NULL_HANDLE is still skipped and counted");
    }

    @Test
    void copiesAreRegroupedByDestinationInFirstAppearanceOrder() throws IOException {
        String body = flushUploadsBody();
        assertTrue(body.contains("distinctDestinations[distinctCount++] = destination;"),
                "distinct destinations are collected in first-appearance order");
        assertTrue(body.contains("long batchDestination = distinctDestinations[d];"),
                "recording iterates one destination group at a time");
        assertTrue(body.contains("if (destinations[i] != batchDestination)"),
                "within a group only that destination's copies are recorded");
        assertFalse(body.contains("destination != batchDestination || batchCount == maxBatchRegions"),
                "the old consecutive-run split (one call per destination switch) is gone");
    }

    @Test
    void regionChunkLimitStillAppliesPerRecordedCall() throws IOException {
        String body = flushUploadsBody();
        assertTrue(body.contains("int maxBatchRegions = Math.min(64, this.pendingUploads.size());"),
                "the 64-region cap per vkCmdCopyBuffer is unchanged");
        assertTrue(body.contains("if (batchCount == maxBatchRegions)"),
                "a full chunk is flushed before recording the next region of the same destination");
    }
}
