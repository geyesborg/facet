package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K12 instrument (facet-1494k12-1218, PREREG in
 * facet-1494k12-1218/PREREG.md): the pre-registered verdict bands over the
 * per-writer target/timing attribution sums. Pure production decisions, no
 * device required.
 */
class Discrim1494K12ContractTest {

    @Test
    void k12BandFollowsThePreregisteredBands() {
        // No writer events at all: the instrument saw nothing, do not judge.
        assertEquals("INSTRUMENT_FAIL", Discrim1494PresentProbe.k12Band(0, 0, 0, 0, 0));
        // A writer hit the presented image in a CB submitted by the fold.
        assertEquals("WRITER_TARGET_BYFOLD", Discrim1494PresentProbe.k12Band(1, 0, 0, 0, 0));
        assertEquals("WRITER_TARGET_BYFOLD", Discrim1494PresentProbe.k12Band(3, 2, 1, 9, 9));
        // Target writers exist but none was submitted by the fold.
        assertEquals("WRITER_TARGET_UNSUBMITTED", Discrim1494PresentProbe.k12Band(0, 1, 0, 0, 0));
        assertEquals("WRITER_TARGET_UNSUBMITTED", Discrim1494PresentProbe.k12Band(0, 0, 2, 5, 0));
        // Writers fired only at other or unknown targets: overwrite rejected.
        assertEquals("WRITER_OVERWRITE_REJECTED", Discrim1494PresentProbe.k12Band(0, 0, 0, 1, 0));
        assertEquals("WRITER_OVERWRITE_REJECTED", Discrim1494PresentProbe.k12Band(0, 0, 0, 0, 7));
    }

    @Test
    void k12WriterKindsAreDistinct() {
        assertEquals(1, Discrim1494PresentProbe.K12_WRITER_LANE3);
        assertEquals(2, Discrim1494PresentProbe.K12_WRITER_HUD);
    }
}
