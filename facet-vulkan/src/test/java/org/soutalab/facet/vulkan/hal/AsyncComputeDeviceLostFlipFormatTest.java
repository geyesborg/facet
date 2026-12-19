package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the issue #1878 instrument 1 line (PREREG-1878-SUBMITSEAT):
 * {@link AsyncComputeQueue#formatDeviceLostFlip} renders the transition nanoTime and
 * the compute timeline's last submitted / completed counters under the
 * {@code FACET_ACQ_DEVICE_LOST_FLIP} tag, the fields the submit-seat leg orders the
 * compute-side loss against the graphics-side failure with. The formatter is a
 * device-free pure extraction, so this test executes the production code path.
 */
class AsyncComputeDeviceLostFlipFormatTest {

    @Test
    void rendersFlipLineWithCounters() {
        assertEquals("FACET_ACQ_DEVICE_LOST_FLIP nanos=123456789 lastSubmitted=10 completed=9",
                AsyncComputeQueue.formatDeviceLostFlip(123456789L, 10L, 9L));
    }

    @Test
    void rendersGuardedReadFailureAsMinusOne() {
        assertEquals("FACET_ACQ_DEVICE_LOST_FLIP nanos=42 lastSubmitted=10 completed=-1",
                AsyncComputeQueue.formatDeviceLostFlip(42L, 10L, -1L));
    }
}
