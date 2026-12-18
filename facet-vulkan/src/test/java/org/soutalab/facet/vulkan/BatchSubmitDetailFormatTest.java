package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies {@link VulkanContext#formatBatchSubmitDetail} renders the composition the
 * issue #1878 separation turns on: the batch identity, the cross-queue timeline wait it
 * carries, and each entry's kind, command buffer and semaphore counts. The formatter is
 * a device-free pure extraction, so this test executes the production code path.
 */
class BatchSubmitDetailFormatTest {

    @Test
    void rendersWaitAndPerEntryComposition() {
        String detail = VulkanContext.formatBatchSubmitDetail(
                2073L, 2073L,
                140012345678L, 41L, 0x1000,
                false,
                new int[]{2, -1, -1, -1, -1},
                new boolean[]{false, true, false, true, false},
                new long[]{0x1000L, 0x2000L, 0L, 0x4000L, 0x5000L},
                new int[]{1, 0, 0, 0, 0},
                new int[]{0, 0, 0, 0, 1});
        assertEquals("serial=2073 timelineValue=2073"
                + " waitTimeline{sem=140012345678 value=41 stage=0x1000}"
                + " resolverBatch=false entries=5 ["
                + "0:frame2/cb=0x1000/w1/s0"
                + " 1:external/cb=0x2000/w0/s0"
                + " 2:deferred/cb=null/w0/s0"
                + " 3:external/cb=0x4000/w0/s0"
                + " 4:deferred/cb=0x5000/w0/s1]", detail);
    }

    @Test
    void rendersNoWaitBatchWithZeroEntries() {
        String detail = VulkanContext.formatBatchSubmitDetail(
                7L, 0L, 0L, 0L, 0, true,
                new int[0], new boolean[0], new long[0], new int[0], new int[0]);
        assertEquals("serial=7 timelineValue=0"
                + " waitTimeline{sem=0 value=0 stage=0x0}"
                + " resolverBatch=true entries=0 []", detail);
    }
}
