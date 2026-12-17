package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The device-loss submit ledger's per-batch form (q-facet-v040-2075/2092): the format is the contract a
 * loss log is read against, and the formatter is a pure function of the batch's recorded numbers, so it
 * is exercised directly without a device.
 */
class SubmitLedgerFormatTest {
    @Test
    void aSubmittedBatchNamesItsSerialTimelineAgeAndComposition() {
        long submitted = 1_000_000_000L;
        long now = submitted + 250_000_000L;
        String line = VulkanContext.facet$formatBatchLedger(64L, 123L, submitted, now, 1, 3, 0);
        assertEquals("serial=64 timeline=123 ageMs=250 entries[f=1 d=3 sem=0]", line);
    }

    @Test
    void aBatchTheQueueNeverAcceptedReadsUnsubmittedNotZeroAge() {
        String line = VulkanContext.facet$formatBatchLedger(65L, 0L, 0L, 5_000_000_000L, 0, 2, 1);
        assertEquals("serial=65 timeline=0 ageMs=unsubmitted entries[f=0 d=2 sem=1]", line);
    }

    @Test
    void ageIsWholeMillisecondsTruncated() {
        String line = VulkanContext.facet$formatBatchLedger(1L, 1L, 0L + 1L, 1L + 1_999_999L, 0, 0, 0);
        assertTrue(line.contains("ageMs=1 "), line);
    }
}
