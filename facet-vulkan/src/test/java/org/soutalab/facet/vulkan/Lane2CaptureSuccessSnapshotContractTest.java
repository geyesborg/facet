package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.InputKind;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.SkySubStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The success-split capture snapshot of hunt Q-4: the verification summary's
 * {@code lane2LastCapture} reading is the last <em>settled</em> session's, so a
 * run whose final frame fails used to lose every earlier successful frame's
 * Lane 2 breakdown - the settle overwrote the one snapshot regardless of the
 * outcome. The coordinator now keeps the last <em>successful</em> settle's
 * counters and shadow block-entity pair beside it, and this test pins that a
 * failed settle moves only the last-settled reading, never the succeeded one.
 */
class Lane2CaptureSuccessSnapshotContractTest {

    @Test
    void aFailedSettleKeepsTheLastSuccessfulCaptureReadable() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        assertNull(coordinator.lastSucceededCaptureCounters(),
                "no settle yet: there is no successful capture to read");

        coordinator.frameId = 7L;
        var good = coordinator.beginCapture(7L);
        assertNotNull(good);
        good.ledger().capture(InputKind.ENTITY, false, true, 0, 0, 0, 0, false, SkySubStage.NONE);
        good.noteShadowGatheredBlockEntities(3);
        good.noteShadowBlockEntityCasterDrawn();
        good.noteShadowBlockEntityCasterDrawn();
        coordinator.settleCapture(7L, true);

        assertEquals(1L, coordinator.lastCaptureCounters().captured());
        assertEquals(coordinator.lastCaptureCounters(), coordinator.lastSucceededCaptureCounters());
        assertEquals(3L, coordinator.lastSucceededCaptureShadowBeGathered());
        assertEquals(2L, coordinator.lastSucceededCaptureShadowBeDrawn());

        coordinator.frameId = 8L;
        var failed = coordinator.beginCapture(8L);
        assertNotNull(failed);
        coordinator.settleCapture(8L, false);

        // The last-settled reading is the failed frame's...
        assertEquals(0L, coordinator.lastCaptureCounters().captured());
        assertEquals(0L, coordinator.lastCaptureShadowBeGathered());
        assertEquals(0L, coordinator.lastCaptureShadowBeDrawn());
        // ...and the last successful frame's breakdown survives beside it.
        assertEquals(1L, coordinator.lastSucceededCaptureCounters().captured());
        assertEquals(3L, coordinator.lastSucceededCaptureShadowBeGathered());
        assertEquals(2L, coordinator.lastSucceededCaptureShadowBeDrawn());
    }

    @Test
    void aLaterSuccessReplacesTheSucceededSnapshot() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);

        coordinator.frameId = 1L;
        var first = coordinator.beginCapture(1L);
        assertNotNull(first);
        coordinator.settleCapture(1L, true);
        assertEquals(0L, coordinator.lastSucceededCaptureCounters().captured());

        coordinator.frameId = 2L;
        var second = coordinator.beginCapture(2L);
        assertNotNull(second);
        second.ledger().capture(InputKind.TESR, false, false, 0, 0, 0, 0, false, SkySubStage.NONE);
        second.ledger().capture(InputKind.TESR, false, false, 0, 0, 0, 0, false, SkySubStage.NONE);
        second.noteShadowGatheredBlockEntities(5);
        coordinator.settleCapture(2L, true);

        assertEquals(2L, coordinator.lastSucceededCaptureCounters().captured());
        assertEquals(5L, coordinator.lastSucceededCaptureShadowBeGathered());
        assertEquals(0L, coordinator.lastSucceededCaptureShadowBeDrawn());
    }
}
