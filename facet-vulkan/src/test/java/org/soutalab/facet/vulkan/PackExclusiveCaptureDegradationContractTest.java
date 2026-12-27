package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;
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
 * {@link FrameCoordinator#beginCapture(long)}, from the degradation latch -
 * never mid-frame. Since the ON-only cutover (q-0890) the
 * facet.pack.exclusiveCaptureRing probe read is gone: with the latch clear
 * every frame head opens exclusive, whatever value the removed probe token
 * still carries. An exclusive frame's inputs are never queued on the fixed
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
        // The removed probe token, set explicitly off. Since the ON-only
        // cutover (q-0890) nothing reads it: the value survives in these tests
        // only to prove it no longer gates anything.
        System.setProperty(FacetDebugFlags.PROBES_PROPERTY, "facet.pack.exclusiveCaptureRing=false");
    }

    @Test
    void probeOffNoLongerGatesExclusiveCapture() {
        probeOff();
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.frameId = 1L;
        var session = coordinator.beginCapture(1L);
        assertNotNull(session);
        assertTrue(session.exclusiveCapture(),
                "ON-only (q-0890): the exclusiveCaptureRing probe read is deleted, so an explicit"
                        + " probe-off value can no longer keep a frame on the legacy capture");
        assertEquals(1L, coordinator.exclusiveCapturesOpened());
        coordinator.settleCapture(1L, true);
        assertFalse(coordinator.exclusiveCaptureDegraded());
    }

    @Test
    void theDecisionIsMadeAtTheFrameHeadOnly() {
        probeOn();
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.frameId = 2L;
        var session = coordinator.beginCapture(2L);
        assertNotNull(session);
        assertTrue(session.exclusiveCapture());
        probeOff();
        assertTrue(session.exclusiveCapture(),
                "flipping the probe mid-frame must not re-decide the open frame (PC-2)");
        coordinator.settleCapture(2L, true);

        coordinator.frameId = 3L;
        var next = coordinator.beginCapture(3L);
        assertNotNull(next);
        assertTrue(next.exclusiveCapture(),
                "ON-only (q-0890): the next frame head opens exclusive regardless of the probe value");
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

    private static long capture(Lane2CaptureSession session, int marker) {
        float[] transform = new float[16];
        transform[0] = marker;
        return session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                0, false, Lane2CaptureLedger.SkySubStage.NONE,
                0L, 0, 1, 7, transform, transform, marker, marker + 1,
                marker, 0, null, false, 0);
    }

    @Test
    void deferredReaderKeepsItsDrawAfterTheNextFrameReusesTheInputId() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        org.junit.jupiter.api.Assumptions.assumeTrue(FrameCoordinator.FRAME_SLOTS >= 2);
        coordinator.frameId = 41L;
        coordinator.frameSlot = 0;
        var first = coordinator.beginCapture(41L);
        long id = capture(first, 101);
        first.seal();
        coordinator.settleCapture(41L, true);

        coordinator.frameId = 42L;
        coordinator.frameSlot = 1;
        var second = coordinator.beginCapture(42L);
        assertEquals(id, capture(second, 202));
        second.seal();

        // Read only after the second capture to exercise lazy payload access.
        assertEquals(101L, first.payload(id).textureView());
        assertEquals(102L, first.payload(id).textureSampler());
        assertEquals(101f, first.inputModelViewElement(id, 0));
        assertEquals(202L, second.payload(id).textureView());
        coordinator.settleCapture(42L, true);
    }
}
