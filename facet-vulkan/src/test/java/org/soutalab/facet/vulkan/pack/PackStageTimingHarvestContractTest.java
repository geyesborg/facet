package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pack stage-timing harvest contract (S7 wave 2; the defect is
 * diagnosed in S7-WAVE1-2026-12-03 §2.3): {@code writeTimestamp} stops one
 * short of {@code MAX_STAGE_QUERIES}, so the tail of each slot's query
 * range is reset but never written, and a whole-range
 * {@code vkGetQueryPoolResults} without PARTIAL_BIT returns VK_NOT_READY
 * on that tail forever - the stage rows stayed permanently empty while
 * the wiring around them was complete. This contract pins the fixed
 * harvest shape:
 *
 * <ul>
 *   <li>the read covers only the written prefix of the slot's range (the
 *       largest recorded span end, plus one), never the whole range;</li>
 *   <li>the read carries PARTIAL_BIT (an unready prefix query cannot veto
 *       the whole harvest) and WITH_AVAILABILITY_BIT (each span reads
 *       only when both endpoint availability words are set, at the
 *       two-long stride the availability layout imposes).</li>
 * </ul>
 */
class PackStageTimingHarvestContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static String readBackTimingsBody() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int start = executor.indexOf("private void readBackTimings");
        int end = executor.indexOf("public Map<String, Long> stageTimingsNanos");
        assertTrue(start >= 0 && end > start, "readBackTimings body located");
        return executor.substring(start, end);
    }

    @Test
    void harvestReadsOnlyTheWrittenPrefix() throws IOException {
        String body = readBackTimingsBody();
        assertFalse(body.contains("slot * MAX_STAGE_QUERIES, MAX_STAGE_QUERIES"),
                "the whole-range read returns VK_NOT_READY on the never-written tail");
        assertTrue(body.contains("queryCount"),
                "the read length is the written prefix derived from the recorded spans");
    }

    @Test
    void harvestCarriesPartialAndAvailabilityBits() throws IOException {
        String body = readBackTimingsBody();
        assertTrue(body.contains("VK_QUERY_RESULT_PARTIAL_BIT"),
                "PARTIAL_BIT keeps one unready query from vetoing the harvest");
        assertTrue(body.contains("VK_QUERY_RESULT_WITH_AVAILABILITY_BIT"),
                "availability words decide which spans may be read");
        assertTrue(body.contains("16L"),
                "the availability layout doubles the per-query stride to 16 bytes");
    }

    @Test
    void spansReadOnlyWhenBothEndpointsAreAvailable() throws IOException {
        String body = readBackTimingsBody();
        assertTrue(body.contains("results.get(start * 2 + 1)"),
                "the start endpoint's availability word gates the span");
        assertTrue(body.contains("results.get(end * 2 + 1)"),
                "the end endpoint's availability word gates the span");
    }
}
