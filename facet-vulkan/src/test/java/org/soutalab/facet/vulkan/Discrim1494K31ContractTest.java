package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K31 verdict band (PREREG-K31, issue #1494
 * comment 7868589663): the band a K31 leg reads to place the pause-open
 * blackening inside the B4 interval - the materialize
 * clear-without-blit branch, the blit/barrier pair, or the window
 * between materialize exit and the publish door. Executes the pure
 * production decision, no device required.
 */
class Discrim1494K31ContractTest {

    @Test
    void bandNamesTheClearBranchWhenMaterializeTookUndefinedClear() {
        assertEquals("K31-A", Discrim1494PresentProbe.k31Band(
                true, true, true, false, true, true, true, true));
    }

    @Test
    void bandNamesTheBlitPairWhenBorrowedIsNonBlackAndOwnedIsFullBlack() {
        assertEquals("K31-B", Discrim1494PresentProbe.k31Band(
                true, false, true, false, true, true, true, true));
    }

    @Test
    void bandNamesThePublishWindowWhenBothMaterializeImagesAreNonBlack() {
        assertEquals("K31-C", Discrim1494PresentProbe.k31Band(
                true, false, true, false, true, false, true, true));
    }

    @Test
    void bandIsInconclusiveWhenASeatIsMissing() {
        assertEquals("K31-D", Discrim1494PresentProbe.k31Band(
                false, false, true, false, true, false, true, true));
        assertEquals("K31-D", Discrim1494PresentProbe.k31Band(
                true, false, false, false, true, false, true, true));
        assertEquals("K31-D", Discrim1494PresentProbe.k31Band(
                true, false, true, false, true, false, false, false));
    }

    @Test
    void bandIsInconclusiveWhenNoSeatIsBlack() {
        // Every seat non-black while the present is pure black
        // contradicts the K30 result, so the band must not claim a seat.
        assertEquals("K31-D", Discrim1494PresentProbe.k31Band(
                true, false, true, false, true, false, true, false));
    }

    @Test
    void branchTextCarriesLayoutsHandlesAndBranch() {
        assertEquals("rec=UNDEFINED tracked=UNDEFINED owned=SHADER_READ_ONLY_OPTIMAL"
                        + " borrowed=0x2cc ownedImg=0x2dd branch=UNDEFINED_CLEAR",
                Discrim1494PresentProbe.k31BranchText(0, 0, 5, 0x2ccL, 0x2ddL, true));
        assertEquals("rec=COLOR_ATTACHMENT_OPTIMAL tracked=COLOR_ATTACHMENT_OPTIMAL"
                        + " owned=SHADER_READ_ONLY_OPTIMAL"
                        + " borrowed=0x2cc ownedImg=0x2dd branch=BLIT",
                Discrim1494PresentProbe.k31BranchText(2, 2, 5, 0x2ccL, 0x2ddL, false));
    }
}
