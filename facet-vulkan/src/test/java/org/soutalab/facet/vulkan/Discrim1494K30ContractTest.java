package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K30 verdict band (PREREG-K30): the band a
 * K30 leg reads to place the pause-open blackening in exactly one
 * interval between the sink fragment output and the publish door.
 * Executes the pure production decision, no device required.
 */
class Discrim1494K30ContractTest {

    @Test
    void fullBlackRequiresEveryPixelBlack() {
        assertTrue(Discrim1494PresentProbe.k30FullBlack(921600, 921600));
        assertFalse(Discrim1494PresentProbe.k30FullBlack(921599, 921600));
        assertFalse(Discrim1494PresentProbe.k30FullBlack(0, 0));
    }

    @Test
    void bandNamesTheStoreIntervalWhenP1IsAlreadyBlack() {
        assertEquals("K30-A", Discrim1494PresentProbe.k30Band(
                true, true, true, true, true, true));
    }

    @Test
    void bandNamesThePostSinkIntervalWhenBlackAppearsByP2() {
        assertEquals("K30-B", Discrim1494PresentProbe.k30Band(
                true, false, true, true, true, true));
    }

    @Test
    void bandNamesTheSubmitToPublishIntervalWhenBlackAppearsByM1() {
        assertEquals("K30-C", Discrim1494PresentProbe.k30Band(
                true, false, true, false, true, true));
    }

    @Test
    void bandIsInconclusiveWhenASeatIsMissing() {
        assertEquals("K30-D", Discrim1494PresentProbe.k30Band(
                false, false, true, true, true, true));
        assertEquals("K30-D", Discrim1494PresentProbe.k30Band(
                true, false, false, false, true, true));
    }

    @Test
    void bandIsInconclusiveWhenNoSeatIsBlack() {
        // All seats non-black while the present is pure black contradicts
        // the K29 result, so the band must not claim a single seat.
        assertEquals("K30-D", Discrim1494PresentProbe.k30Band(
                true, false, true, false, true, false));
    }

    @Test
    void entryTextCarriesGuestImageAndBlackFraction() {
        int[] pixels = new int[4];
        assertEquals("568:0x2cc:4/4",
                Discrim1494PresentProbe.k29EntryText(568, 0x2ccL, pixels));
        assertEquals("0:0x2cc:NA:no-readback",
                Discrim1494PresentProbe.k29EntryText(0, 0x2ccL, null));
    }
}
