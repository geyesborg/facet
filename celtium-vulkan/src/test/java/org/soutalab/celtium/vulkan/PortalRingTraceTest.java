package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the R-161 portal ring's reading contract: a seat prints when its watched tuple changes
 * (and on the snapshot cadence), stays silent while the tuple stands, and the announce seat is
 * filtered to the portal rect - so a leg log's silence is continuity, never a dead instrument.
 */
class PortalRingTraceTest {

    private final List<String> lines = new ArrayList<>();

    @BeforeEach
    void arm() {
        PortalRingTrace.resetForTest();
        PortalRingTrace.setSinkForTest(lines::add);
        PortalRingTrace.setArmedForTest(true);
    }

    @AfterEach
    void disarm() {
        PortalRingTrace.setArmedForTest(false);
        PortalRingTrace.resetForTest();
    }

    private void portalAnnounce(int bound, VulkanGlTexture resolved, boolean ok) {
        PortalRingTrace.announce(bound, 0, 13, resolved, false, ok, 336, 32, 16, 16);
    }

    @Test
    void announcePrintsOnChangeAndSuppressesRepeats() {
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        portalAnnounce(13, texture, true);
        portalAnnounce(13, texture, true);
        portalAnnounce(13, texture, true);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("CELTIUM_PORTAL_RING ANN"));
        assertTrue(lines.get(0).contains("bound=13"));
        assertTrue(lines.get(0).contains("mismatch=0"));

        // The candidate-1 signature: the same rect filed under another name. The first
        // mismatch also dumps the binding ring, so the announce adds two sink entries.
        portalAnnounce(7, texture, true);
        assertEquals(3, lines.size());
        assertTrue(lines.get(1).contains("bound=7"));
        assertTrue(lines.get(1).contains("mismatch=1"));
        assertTrue(lines.get(2).contains("BINDTRACE"));
    }

    @Test
    void announceIgnoresOtherRects() {
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        PortalRingTrace.announce(13, 0, 13, texture, false, true, 0, 0, 16, 16);
        PortalRingTrace.announce(13, 0, 13, texture, false, true, 336, 32, 16, 32);
        assertEquals(0, lines.size());
    }

    @Test
    void announceSnapshotProvesContinuity() {
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        for (int i = 0; i < PortalRingTrace.ANNOUNCE_SNAPSHOT_EVERY; i++) {
            portalAnnounce(13, texture, true);
        }
        // First call prints (initial change), the rest are suppressed until the snapshot call.
        assertEquals(2, lines.size());
        assertTrue(lines.get(1).contains("snap=1"));
    }

    @Test
    void refreshSeparatesHeldFromEntry() {
        VulkanGlTexture held = VulkanGlTexture.uncreatedForTest();
        VulkanGlTexture other = VulkanGlTexture.uncreatedForTest();
        PortalRingTrace.refresh(13, held, held);
        PortalRingTrace.refresh(13, held, held);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("match=1"));

        // The candidate-2 signature: same name, the entry became another instance.
        PortalRingTrace.refresh(13, held, other);
        assertEquals(2, lines.size());
        assertTrue(lines.get(1).contains("match=0"));
        assertTrue(lines.get(1).contains("held=" + held.instanceSerial()));
        assertTrue(lines.get(1).contains("entry=" + other.instanceSerial()));
    }

    @Test
    void descriptorFollowsTheView() {
        VulkanGlTexture held = VulkanGlTexture.uncreatedForTest();
        PortalRingTrace.descriptor(10L, held, 4242L, held);
        PortalRingTrace.descriptor(11L, held, 4242L, held);
        assertEquals(1, lines.size());
        PortalRingTrace.descriptor(12L, held, 9999L, held);
        assertEquals(2, lines.size());
        assertTrue(lines.get(1).contains("view=9999"));
    }

    @Test
    void firstMismatchDumpsTheBindingRing() {
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        PortalRingTrace.noteBinding("bind unit=0 old=13 new=7");
        portalAnnounce(13, texture, true);
        assertEquals(1, lines.size());
        portalAnnounce(7, texture, true);
        // The mismatch line plus its BINDTRACE dump (header + the one recorded event).
        assertEquals(3, lines.size());
        assertTrue(lines.get(2).contains("BINDTRACE"));
        // A second mismatch does not dump again.
        portalAnnounce(13, texture, true);
        portalAnnounce(7, texture, true);
        assertEquals(5, lines.size());
    }
}
