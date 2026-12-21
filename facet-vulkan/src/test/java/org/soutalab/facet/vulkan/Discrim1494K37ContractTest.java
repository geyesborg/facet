package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K37 Lane 3 replay ordering instrument (PREREG-K37):
 * one shared sequence ledger keyed by VkImage handle and separately by registry
 * identity across seats 1-6 (VulkanDirectGlSink.beginSideRendering, Lane 2 window
 * begin, pair creation/recreation, every pair clear route, publish door join, and
 * Lane 3 main-target draws sampling a pair image). Executes the real production
 * apply/join state on the probe without a Vulkan device.
 */
class Discrim1494K37ContractTest {

    private static final long PAIR_IMAGE_OLD = 0x152d700000152d1L;
    private static final long PAIR_IMAGE_NEW = 0x152d700000152d7L;
    private static final long OTHER_IMAGE = 0x999900000000001L;
    private static final long PAIR_ID = 0x7484d357L;
    private static final long OTHER_ID = 0x12345678L;

    @Test
    void sideDrawAfterFirstPublishReadsAsK37A() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.resetK37ForTest();

        long clearTag = Discrim1494PresentProbe.applyK37PairClear(
                PAIR_IMAGE_NEW, PAIR_ID, "win-deferred", false);
        long firstDoorTag = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE_NEW, 100L)[0];
        Discrim1494PresentProbe.K37DoorJoin firstDoor = Discrim1494PresentProbe.applyK37DoorJoin(
                PAIR_IMAGE_NEW, PAIR_ID, firstDoorTag, 567, false);
        assertEquals(clearTag, firstDoor.imgLastTag);
        assertEquals("clear:win-deferred", firstDoor.imgLastKind);
        assertEquals(-1L, firstDoor.sideDraws);

        long sideDrawTag = Discrim1494PresentProbe.applyK37SideBegin(
                PAIR_IMAGE_NEW, PAIR_ID, true, false, 567, false);
        assertTrue(sideDrawTag > firstDoorTag);

        long secondDoorTag = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE_NEW, 105L)[0];
        Discrim1494PresentProbe.K37DoorJoin secondDoor = Discrim1494PresentProbe.applyK37DoorJoin(
                PAIR_IMAGE_NEW, PAIR_ID, secondDoorTag, 567, false);
        assertEquals(sideDrawTag, secondDoor.imgLastTag);
        assertEquals("side-draw", secondDoor.imgLastKind);
        assertEquals(1L, secondDoor.sideDraws);
        assertEquals(sideDrawTag, secondDoor.sideLastDrawTag);
        assertTrue(secondDoor.sideLastDrawTag > firstDoorTag);
    }

    @Test
    void recreationBetweenSideDrawAndPublishReadsAsK37B() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.resetK37ForTest();

        long drawOldTag = Discrim1494PresentProbe.applyK37SideBegin(
                PAIR_IMAGE_OLD, PAIR_ID, true, false, 567, false);
        long recreateTag = Discrim1494PresentProbe.applyK37PairCreate(
                PAIR_ID, PAIR_IMAGE_OLD, PAIR_IMAGE_NEW, "ensure", false);
        assertTrue(recreateTag > drawOldTag);

        long doorTag = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE_NEW, 200L)[0];
        Discrim1494PresentProbe.K37DoorJoin door = Discrim1494PresentProbe.applyK37DoorJoin(
                PAIR_IMAGE_NEW, PAIR_ID, doorTag, 567, false);
        assertEquals(recreateTag, door.imgLastTag);
        assertEquals("pair-recreate", door.imgLastKind);
        assertEquals(recreateTag, door.idLastTag);
        assertEquals(-1L, door.sideDraws);
        assertEquals(1L, door.sideDrawsTotal);
    }

    @Test
    void identityKeySplitBetweenImageAndDoorReadsAsK37C() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.resetK37ForTest();

        long drawTag = Discrim1494PresentProbe.applyK37SideBegin(
                PAIR_IMAGE_NEW, OTHER_ID, true, false, 567, false);
        long doorTag = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE_NEW, 300L)[0];
        Discrim1494PresentProbe.K37DoorJoin door = Discrim1494PresentProbe.applyK37DoorJoin(
                PAIR_IMAGE_NEW, PAIR_ID, doorTag, 567, false);
        assertEquals(drawTag, door.imgLastTag);
        assertEquals("side-draw", door.imgLastKind);
        assertEquals(-1L, door.idLastTag);
        assertNull(door.idLastKind);
    }

    @Test
    void otherImageSideDrawsProvidePositiveControlForK37D() {
        Discrim1494PresentProbe.resetK34ForTest();
        Discrim1494PresentProbe.resetK37ForTest();

        Discrim1494PresentProbe.applyK37SideBegin(OTHER_IMAGE, Long.MIN_VALUE, false, false, 0, false);
        Discrim1494PresentProbe.applyK37SideBegin(OTHER_IMAGE, Long.MIN_VALUE, false, true, 0, false);
        long sampleTag = Discrim1494PresentProbe.applyK37MainSample(PAIR_IMAGE_NEW, PAIR_ID, 9L, false);

        long doorTag = Discrim1494PresentProbe.applyK34DoorJoin(PAIR_IMAGE_NEW, 400L)[0];
        Discrim1494PresentProbe.K37DoorJoin door = Discrim1494PresentProbe.applyK37DoorJoin(
                PAIR_IMAGE_NEW, PAIR_ID, doorTag, 567, false);
        assertEquals(sampleTag, door.imgLastTag);
        assertEquals("main-sample", door.imgLastKind);
        assertEquals(-1L, door.sideDraws);
        assertEquals(1L, door.sideDrawsTotal);
        assertEquals(1L, door.sideClearsTotal);
    }
}
