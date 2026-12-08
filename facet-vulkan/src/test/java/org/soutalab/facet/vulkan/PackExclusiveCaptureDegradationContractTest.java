package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The exclusive capture's degradation contract (final-form Step 4, PC-2): the
 * exclusive/legacy decision is made once, at the frame head in
 * {@link FrameCoordinator#beginCapture(long)}, from the probe and the latch -
 * never mid-frame. An exclusive frame's inputs are never queued on the fixed
 * path, so a failed exclusive settle has no Lane 2 work to replay and that
 * frame's Lane 2 draws are lost; the latch is what bounds the loss to the
 * failing frame: captures open legacy from the next frame on, and only a
 * legacy settle that succeeds - the proof the pack executes again - clears
 * the latch and lets a later frame open exclusive once more.
 */
class PackExclusiveCaptureDegradationContractTest {

    private String savedProbes;

    @BeforeEach
    void saveProbes() {
        this.savedProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
    }

    @AfterEach
    void restoreProbes() {
        if (this.savedProbes == null) {
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
        } else {
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY, this.savedProbes);
        }
    }

    private void probeOn() {
        System.setProperty(FacetDebugFlags.PROBES_PROPERTY, "facet.pack.exclusiveCaptureRing=true");
    }

    private void probeOff() {
        // Explicit off: the probe's default is on since final-form Step 1, so
        // clearing the property no longer turns it off.
        System.setProperty(FacetDebugFlags.PROBES_PROPERTY, "facet.pack.exclusiveCaptureRing=false");
    }

    @Test
    void probeOffNeverOpensExclusive() {
        probeOff();
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.frameId = 1L;
        var session = coordinator.beginCapture(1L);
        assertNotNull(session);
        assertFalse(session.exclusiveCapture(), "probe off keeps every frame on the legacy capture");
        assertEquals(0L, coordinator.exclusiveCapturesOpened());
        coordinator.settleCapture(1L, true);
        assertFalse(coordinator.exclusiveCaptureDegraded());
    }

    @Test
    void theDecisionIsMadeAtTheFrameHeadOnly() {
        probeOff();
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.frameId = 2L;
        var session = coordinator.beginCapture(2L);
        assertNotNull(session);
        assertFalse(session.exclusiveCapture());
        probeOn();
        assertFalse(session.exclusiveCapture(),
                "flipping the probe mid-frame must not re-decide the open frame (PC-2)");
        coordinator.settleCapture(2L, true);

        coordinator.frameId = 3L;
        var next = coordinator.beginCapture(3L);
        assertNotNull(next);
        assertTrue(next.exclusiveCapture(), "the next frame head reads the probe as it now stands");
        coordinator.settleCapture(3L, true);
    }

    @Test
    void aFailedExclusiveSettleDegradesUntilALegacySuccess() {
        probeOn();
        FrameCoordinator coordinator = new FrameCoordinator(null, null);

        coordinator.frameId = 10L;
        var exclusive = coordinator.beginCapture(10L);
        assertNotNull(exclusive);
        assertTrue(exclusive.exclusiveCapture());
        assertEquals(1L, coordinator.exclusiveCapturesOpened());
        coordinator.settleCapture(10L, false);
        assertTrue(coordinator.exclusiveCaptureDegraded(),
                "the failed exclusive settle raises the latch: that frame's Lane 2 draws are lost,"
                        + " and no later frame may be lost the same way until the pack proves itself");
        assertEquals(1L, coordinator.exclusiveCaptureSettleFailures());

        coordinator.frameId = 11L;
        var legacy = coordinator.beginCapture(11L);
        assertNotNull(legacy);
        assertFalse(legacy.exclusiveCapture(), "the frame after the failure opens legacy");
        assertEquals(1L, coordinator.exclusiveCapturesOpened(), "no new exclusive capture opened");
        coordinator.settleCapture(11L, false);
        assertTrue(coordinator.exclusiveCaptureDegraded(),
                "a legacy failure is no proof of recovery: the latch holds");

        coordinator.frameId = 12L;
        var stillLegacy = coordinator.beginCapture(12L);
        assertNotNull(stillLegacy);
        assertFalse(stillLegacy.exclusiveCapture());
        coordinator.settleCapture(12L, true);
        assertFalse(coordinator.exclusiveCaptureDegraded(),
                "a legacy success is the proof the pack executes again: the latch clears");

        coordinator.frameId = 13L;
        var exclusiveAgain = coordinator.beginCapture(13L);
        assertNotNull(exclusiveAgain);
        assertTrue(exclusiveAgain.exclusiveCapture(),
                "with the latch cleared, the frame head opens exclusive again");
        assertEquals(2L, coordinator.exclusiveCapturesOpened());
        coordinator.settleCapture(13L, true);
        assertFalse(coordinator.exclusiveCaptureDegraded(),
                "a successful exclusive settle never raises the latch");
        assertEquals(1L, coordinator.exclusiveCaptureSettleFailures());
    }
}
