package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K33 door-ordering instrument (PREREG-K33):
 * the line the publish door prints, while the K32 census is armed, for a
 * chain-pair publication - the pair's own creation/clear counters and the
 * immediate-group state for the published identity at door time. That is
 * the evidence a K33 leg reads to separate a door that fired before the
 * pair's producing draw was recorded from a pass the game never issued in
 * the frame. Executes the pure production text form, no device required.
 * The K34 order-tag fields (PREREG-K34) ride at the line's tail; their
 * join semantics are contracted by Discrim1494K34ContractTest.
 */
class Discrim1494K33ContractTest {

    @Test
    void doorLineCarriesPairCountersAndGroupStateForTheIdentity() {
        String line = Discrim1494PresentProbe.k33DoorText(568, 0x1e06bd75L, 87L,
                1, 3, 0, 2, false, 41L, 7L,
                12L, 4, 9L, 128L, 3L);
        assertEquals("FACET_K33_DOOR guest=568 identity=0x1e06bd75 frame=87"
                + " pairCreations=1 pairClears=3 queuedForIdentity=0 recordedForIdentity=2"
                + " currentGroupForIdentity=false gameClearsQueued=41 gameClearsInPass=7"
                + " k34DoorTag=12 k34LastWindowSeq=4 k34LastWindowTag=9"
                + " k34LastWindowDraws=128 k34LastClearTag=3", line);
    }

    @Test
    void doorLineKeepsTheUnrecordedProducingGroupReadable() {
        // The K33-A shape: the producing group is still queued at door time.
        String line = Discrim1494PresentProbe.k33DoorText(568, 0x1e06bd75L, 87L,
                1, 3, 1, 0, true, 41L, 7L,
                12L, -1, -1L, -1L, 3L);
        assertTrue(line.contains("queuedForIdentity=1"));
        assertTrue(line.contains("recordedForIdentity=0"));
        assertTrue(line.contains("currentGroupForIdentity=true"));
    }

    @Test
    void doorLineReportsMissingPairAsMinusOne() {
        // The accessors report -1 before the pair exists; the line must keep that readable.
        String line = Discrim1494PresentProbe.k33DoorText(568, 0x1e06bd75L, 87L,
                -1, -1, 0, 0, false, 0L, 0L,
                1L, -1, -1L, -1L, -1L);
        assertTrue(line.contains("pairCreations=-1"));
        assertTrue(line.contains("pairClears=-1"));
        assertTrue(line.contains("k34LastWindowTag=-1"));
        assertTrue(line.contains("k34LastClearTag=-1"));
    }
}
