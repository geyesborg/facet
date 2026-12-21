package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K34 Lane 3 ordering instrument (PREREG-K34):
 * while the K32 census is armed, the pair's recorded clears, the windows
 * recorded against the pair image, and the publish door each take the next
 * value of one shared order counter, and the door join states the newest
 * window and clear beside the door's own tag. That is the evidence a K34
 * leg reads to separate a producing window recorded after the publish
 * (K34-A) from one recorded before it (K34-B) and from a frame with no
 * producing window at all (K34-C). Executes the production apply / join
 * code on the probe's real state, no device required.
 */
class Discrim1494K34ContractTest {

    private static final long PAIR_IMAGE = 0x370000000037L;
    private static final long OTHER_IMAGE = 0x370000000099L;

    @Test
    void windowDrawsReadsClosedOpenAndClampedSpans() {
        assertEquals(60L, Discrim1494PresentProbe.k34WindowDraws(100L, 160L, 999L));
        assertEquals(45L, Discrim1494PresentProbe.k34WindowDraws(100L, -1L, 145L));
        assertEquals(0L, Discrim1494PresentProbe.k34WindowDraws(100L, -1L, 90L));
    }

    @Test
    void doorJoinWithoutAnyWindowOrClearReportsMinusOnes() {
        Discrim1494PresentProbe.resetK34ForTest();
        long[] join = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE, 500L);
        assertEquals(1L, join[0]);
        assertEquals(-1L, join[1]);
        assertEquals(-1L, join[2]);
        assertEquals(-1L, join[3]);
        assertEquals(-1L, join[4]);
    }

    @Test
    void producingWindowRecordedAfterThePublishReadsAsK34A() {
        Discrim1494PresentProbe.resetK34ForTest();
        // The pair's clear is recorded first, then the publish door fires
        // with no window yet: the door's own tag is 2, the clear's is 1.
        Discrim1494PresentProbe.applyK34PairClear(PAIR_IMAGE);
        long[] firstDoor = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE, 1000L);
        assertEquals(2L, firstDoor[0]);
        assertEquals(-1L, firstDoor[2]);
        assertEquals(1L, firstDoor[4]);
        // The producing window is recorded after that publish and closes
        // with 15 draws; the next door sees it with a tag beyond the
        // first door's tag, which is the K34-A reading.
        Discrim1494PresentProbe.applyK34WindowBegin(PAIR_IMAGE, 1000L);
        Discrim1494PresentProbe.applyK34CloseWindows(1015L);
        long[] secondDoor = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE, 2000L);
        assertEquals(4L, secondDoor[0]);
        assertEquals(0L, secondDoor[1]);
        assertEquals(3L, secondDoor[2]);
        assertEquals(15L, secondDoor[3]);
        assertEquals(1L, secondDoor[4]);
    }

    @Test
    void producingWindowRecordedBeforeThePublishReadsAsK34B() {
        Discrim1494PresentProbe.resetK34ForTest();
        // The producing window (7 draws) is recorded and closed before the
        // pair's clear and the publish: window tag 1, clear tag 2, door 3.
        Discrim1494PresentProbe.applyK34WindowBegin(PAIR_IMAGE, 40L);
        Discrim1494PresentProbe.applyK34CloseWindows(47L);
        Discrim1494PresentProbe.applyK34PairClear(PAIR_IMAGE);
        long[] door = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE, 900L);
        assertEquals(3L, door[0]);
        assertEquals(0L, door[1]);
        assertEquals(1L, door[2]);
        assertEquals(7L, door[3]);
        assertEquals(2L, door[4]);
    }

    @Test
    void openWindowDrawsAreReadAtDoorTimeAndOtherImagesDoNotLeak() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.applyK34WindowBegin(OTHER_IMAGE, 10L);
        Discrim1494PresentProbe.applyK34WindowBegin(PAIR_IMAGE, 100L);
        long[] door = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE, 130L);
        // The pair's own window is seq 1 (the other image's took seq 0),
        // still open at door time, so its draws read as of the door.
        assertEquals(1L, door[1]);
        assertEquals(30L, door[3]);
        assertEquals(-1L, door[4]);
    }
}
