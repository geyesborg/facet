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
    private static final String QUEUE_ACCESS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/QueueAccess.java";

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
        assertTrue(context.contains("QueueAccess.presentsIssued()"),
                "the census presents snapshot must be the actual-present counter (census v2)");
        assertTrue(context.contains("frameTimeline.lastAllocatedValue()"),
                "the census timeline snapshot must be the timeline's last allocated value (census v2)");
        assertFalse(context.contains("burstTimelineAllocated"),
                "the v1 submitBatch-local allocation flag must not feed the census (census v2)");
    }

    @Test
    void presentsAreCountedAtTheQueueAccessChokePoint() throws IOException {
        String queueAccess = read(QUEUE_ACCESS);
        assertTrue(queueAccess.contains("presentsIssued++"),
                "QueueAccess.present must count every vkQueuePresentKHR call it issues");
        String census = stripComments(read(CENSUS));
        assertFalse(census.contains("rawPresentSubmits"),
                "the census must not derive presents from the present-accompanying submit counter");
    }

    /**
     * Removes block and line comments so a wiring pin checks code, not
     * documentation: the census javadoc names the v1 counter it replaced,
     * and that historical mention is not a derivation. String and char
     * literals are preserved verbatim.
     */
    private static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        boolean inString = false;
        boolean inChar = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (inString || inChar) {
                out.append(c);
                if (c == '\\' && i + 1 < source.length()) {
                    out.append(source.charAt(++i));
                } else if (inString && c == '"') {
                    inString = false;
                } else if (inChar && c == '\'') {
                    inChar = false;
                }
            } else if (c == '"') {
                inString = true;
                out.append(c);
            } else if (c == '\'') {
                inChar = true;
                out.append(c);
            } else if (c == '/' && next == '*') {
                while (i + 1 < source.length()
                        && !(source.charAt(i) == '*' && source.charAt(i + 1) == '/')) {
                    i++;
                }
                i++;
            } else if (c == '/' && next == '/') {
                while (i < source.length() && source.charAt(i) != '\n') {
                    i++;
                }
                i--;
            } else {
                out.append(c);
            }
        }
        return out.toString();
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
