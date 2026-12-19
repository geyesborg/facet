package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the issue #1878 instrument 2 ring (PREREG-1878-SUBMITSEAT):
 * {@link AcceptedBatchRing} holds the last 64 accepted batches as
 * (serial, timelineValue, nanoTime) triples and renders them oldest-first as one
 * {@code FACET_LAST_ACCEPTED_BATCHES} line. The ring is a device-free pure extraction,
 * so these tests execute the production code path.
 */
class AcceptedBatchRingContractTest {

    @Test
    void emptyRingRendersNoLastSerial() {
        AcceptedBatchRing ring = new AcceptedBatchRing();
        assertEquals(0, ring.size());
        assertEquals(-1L, ring.lastSerial());
        assertEquals("FACET_LAST_ACCEPTED_BATCHES lastSerial=-1 count=0 entries=[]", ring.format());
    }

    @Test
    void recordsRenderOldestFirstWithAllThreeFields() {
        AcceptedBatchRing ring = new AcceptedBatchRing();
        ring.record(1338L, 1338L, 1000L);
        ring.record(1339L, 1339L, 2000L);
        ring.record(1340L, 1340L, 3000L);
        assertEquals(3, ring.size());
        assertEquals(1340L, ring.lastSerial());
        assertEquals("FACET_LAST_ACCEPTED_BATCHES lastSerial=1340 count=3"
                + " entries=[1338:1338:1000 1339:1339:2000 1340:1340:3000]", ring.format());
    }

    @Test
    void wrapAroundKeepsOnlyTheNewestSixtyFour() {
        AcceptedBatchRing ring = new AcceptedBatchRing();
        for (long serial = 1L; serial <= 70L; serial++) {
            ring.record(serial, serial + 100L, serial * 10L);
        }
        assertEquals(AcceptedBatchRing.CAPACITY, ring.size());
        assertEquals(70L, ring.lastSerial());
        String line = ring.format();
        assertTrue(line.startsWith(
                "FACET_LAST_ACCEPTED_BATCHES lastSerial=70 count=64 entries=[7:107:70 "),
                line);
        assertTrue(line.endsWith(" 70:170:700]"), line);
    }
}
