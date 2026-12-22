package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K37-B publish-door adoption rule
 * ({@link Lane2ImmediateRecorder#facet$doorAdoptionIdentity}): when the door's
 * resolved identity has no chain pair yet and the GL name is already published
 * from another identity's pair (the format-class ensure published it under a
 * composite identity on the previous frame), the door adopts that pair's
 * identity instead of ensuring a fresh black-cleared pair and orphaning the
 * content the side draws produced into the previous incarnation. Executes the
 * real production rule without a Vulkan device.
 */
class DoorAdoption1494ContractTest {

    private static final long DOOR_ID = 0x2f7cdef4L;
    private static final long FMT_ID = 0x20000000238L;
    private static final long OLD_IMAGE = 0x19af90000019af9L;
    private static final long NEW_IMAGE = 0x19f280000019f28L;

    @Test
    void adoptsPublishedPairWhenResolvedIdentityHasNoPair() {
        // K37 frame 103: door resolves DOOR_ID (no pair, image 0), the name is
        // published from FMT_ID's pair whose slot-0 image is OLD_IMAGE.
        assertEquals(FMT_ID, Lane2ImmediateRecorder.facet$doorAdoptionIdentity(
                DOOR_ID, 0L, FMT_ID, OLD_IMAGE, OLD_IMAGE));
    }

    @Test
    void keepsResolvedIdentityWhenItAlreadyHasAPair() {
        // Steady state: the resolved identity's pair exists, so its own image
        // is published even if another pair was published under the name before.
        assertEquals(DOOR_ID, Lane2ImmediateRecorder.facet$doorAdoptionIdentity(
                DOOR_ID, NEW_IMAGE, FMT_ID, OLD_IMAGE, OLD_IMAGE));
    }

    @Test
    void keepsResolvedIdentityWhenPublishedImageIsNotAPairSlot0() {
        // The published image belongs to no chain pair (owner unresolved).
        assertEquals(DOOR_ID, Lane2ImmediateRecorder.facet$doorAdoptionIdentity(
                DOOR_ID, 0L, Long.MIN_VALUE, OLD_IMAGE, 0L));
        // The published image is an extra slot of the owner's pair, not slot 0:
        // its owner's slot-0 image differs from the published image.
        assertEquals(DOOR_ID, Lane2ImmediateRecorder.facet$doorAdoptionIdentity(
                DOOR_ID, 0L, FMT_ID, OLD_IMAGE, NEW_IMAGE));
        // Nothing is published under the name yet.
        assertEquals(DOOR_ID, Lane2ImmediateRecorder.facet$doorAdoptionIdentity(
                DOOR_ID, 0L, Long.MIN_VALUE, 0L, 0L));
    }

    @Test
    void keepsResolvedIdentityWhenItOwnsThePublishedImage() {
        assertEquals(DOOR_ID, Lane2ImmediateRecorder.facet$doorAdoptionIdentity(
                DOOR_ID, 0L, DOOR_ID, OLD_IMAGE, OLD_IMAGE));
    }
}
