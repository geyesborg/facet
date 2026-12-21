package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K35 chain-trigger instrument (PREREG-K35):
 * the K34-C verdict left a blind-seat sub-reading (the pair window ledger
 * may not observe the sink's own FBO begins) and the chain firing trigger
 * itself unobserved. K35 counts pair-ledger window begins by feeding
 * seat, tags sink FBO begins on the shared K34 order counter, and counts
 * VanillaPost chain outcomes by kind with the newest refusal reason, all
 * joined onto the publish door line. Executes the production apply /
 * join code on the probe's real state, no device required.
 */
class Discrim1494K35ContractTest {

    private static final long PAIR_IMAGE = 0x370000000037L;
    private static final long OTHER_IMAGE = 0x370000000099L;

    @Test
    void doorJoinWithoutAnySinkOrChainReportsMinusOnesAndZeros() {
        Discrim1494PresentProbe.resetK35ForTest();
        long[] join = Discrim1494PresentProbe.applyK35DoorJoin(PAIR_IMAGE);
        assertEquals(0L, join[0]);
        assertEquals(0L, join[1]);
        assertEquals(-1L, join[2]);
        assertEquals(-1L, join[3]);
        assertEquals(0L, join[4]);
        assertEquals(0L, join[5]);
        assertEquals(0L, join[6]);
    }

    @Test
    void windowBeginsAreCountedByFeedingSeat() {
        Discrim1494PresentProbe.resetK35ForTest();
        Discrim1494PresentProbe.applyK35WindowSeat(Discrim1494PresentProbe.K35_SEAT_LANE2);
        Discrim1494PresentProbe.applyK35WindowSeat(Discrim1494PresentProbe.K35_SEAT_LANE2);
        Discrim1494PresentProbe.applyK35WindowSeat(Discrim1494PresentProbe.K35_SEAT_FUNNEL);
        Discrim1494PresentProbe.applyK35WindowSeat(0);
        long[] join = Discrim1494PresentProbe.applyK35DoorJoin(PAIR_IMAGE);
        assertEquals(2L, join[0]);
        assertEquals(1L, join[1]);
    }

    @Test
    void sinkBeginsForOtherImagesAreThePositiveControlAndDoNotLeak() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.resetK35ForTest();
        // The sink begins three passes on another image and none on the
        // pair: the seat works, the pair is simply never its target.
        Discrim1494PresentProbe.applyK35SinkBegin(OTHER_IMAGE);
        Discrim1494PresentProbe.applyK35SinkBegin(OTHER_IMAGE);
        Discrim1494PresentProbe.applyK35SinkBegin(OTHER_IMAGE);
        long[] pairJoin = Discrim1494PresentProbe.applyK35DoorJoin(PAIR_IMAGE);
        assertEquals(-1L, pairJoin[2]);
        assertEquals(-1L, pairJoin[3]);
        long[] otherJoin = Discrim1494PresentProbe.applyK35DoorJoin(OTHER_IMAGE);
        assertEquals(3L, otherJoin[2]);
        assertEquals(3L, otherJoin[3]);
    }

    @Test
    void sinkBeginForThePairWithoutALedgerWindowReadsAsTheBlindSeatShape() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.resetK35ForTest();
        Discrim1494PresentProbe.applyK35SinkBegin(PAIR_IMAGE);
        long[] join = Discrim1494PresentProbe.applyK35DoorJoin(PAIR_IMAGE);
        assertEquals(1L, join[2]);
        assertEquals(1L, join[3]);
    }

    @Test
    void chainOutcomesAreCountedByKindAndKeepTheNewestRefusalReason() {
        Discrim1494PresentProbe.resetK35ForTest();
        Discrim1494PresentProbe.applyK35ChainOutcome(0, null);
        Discrim1494PresentProbe.applyK35ChainOutcome(1, "pack-frame-open");
        Discrim1494PresentProbe.applyK35ChainOutcome(1, "unsupplied group input 7");
        Discrim1494PresentProbe.applyK35ChainOutcome(2, "boom");
        long[] join = Discrim1494PresentProbe.applyK35DoorJoin(PAIR_IMAGE);
        assertEquals(1L, join[4]);
        assertEquals(2L, join[5]);
        assertEquals(1L, join[6]);
        assertEquals("boom", Discrim1494PresentProbe.k35ChainReasonText());
    }
}
