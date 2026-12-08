package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for prodwave27b candidate 9: {@code FrameCoordinator.settleCapture} must
 * detach the held-entry queue by swapping it with the drained spare list instead of
 * allocating a copy per capture settle, and the settled list must be drained before
 * the method returns so it can serve as the next spare. Entries added by settle
 * callbacks land in the spare-turned-live queue, as they landed in the cleared queue
 * under the copy form.
 */
class Prodwave27bSettleSwapContractTest {

    @Test
    void settleCaptureSwapsHeldQueueInsteadOfCopying() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java"),
                StandardCharsets.UTF_8);
        assertFalse(source.contains("new ArrayList<>(this.heldEntries)"),
                "settleCapture must not copy the held queue per settle");
        assertTrue(source.contains("private List<HeldEntry> heldEntriesSpare = new ArrayList<>();"),
                "FrameCoordinator must keep a drained spare list for the swap");
        int swap = source.indexOf("this.heldEntries = this.heldEntriesSpare;");
        assertTrue(swap > 0, "settleCapture must swap the spare in as the live queue");
        int drain = source.indexOf("entries.clear();", swap);
        int close = source.indexOf("session.close();", swap);
        assertTrue(drain > swap && close > drain,
                "the settled list must be drained before the session closes, becoming the next spare");
    }
}
