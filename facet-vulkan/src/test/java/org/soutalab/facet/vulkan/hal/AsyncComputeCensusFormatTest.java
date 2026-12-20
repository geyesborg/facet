package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the q-2399 census lines (facet-2400flycont-1220 RESULT section 3,
 * item 1): {@link AsyncComputeQueue#formatSubmitCensus} names each submission's
 * signal value, graphics wait value and completed counter, and
 * {@link AsyncComputeQueue#formatAwaitCensus} closes each bounded await with
 * its duration and raw VkResult, so a stalled compute value is named by the leg
 * evidence itself. Both formatters are device-free pure extractions.
 */
class AsyncComputeCensusFormatTest {

    @Test
    void rendersSubmitCensusLine() {
        assertEquals("FACET_ACQ_SUBMIT nanos=100 signalValue=4 waitGraphicsValue=12 completed=3",
                AsyncComputeQueue.formatSubmitCensus(100L, 4L, 12L, 3L));
    }

    @Test
    void rendersSubmitCensusWithGuardedReadFailure() {
        assertEquals("FACET_ACQ_SUBMIT nanos=100 signalValue=4 waitGraphicsValue=0 completed=-1",
                AsyncComputeQueue.formatSubmitCensus(100L, 4L, 0L, -1L));
    }

    @Test
    void rendersAwaitCensusLine() {
        assertEquals("FACET_ACQ_AWAIT nanos=200 value=4 durationNanos=1000000000 result=0 completed=3",
                AsyncComputeQueue.formatAwaitCensus(200L, 4L, 1_000_000_000L, 0, 3L));
    }
}
