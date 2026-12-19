package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K29 instrument (PREREG-K29): pins the
 * pre-publish readback entry's text form - guest name, image identity and
 * the K28 black/sampled value form - and its NA class for a missing
 * readback.
 */
class Discrim1494K29ContractTest {

    @Test
    void prePublishEntryNamesGuestImageAndValue() {
        int[] pixels = {0xFF000000, 0xFF102030, 0xFF000000, 0xFF000000};
        assertEquals("574:0x1a2b:3/4",
                Discrim1494PresentProbe.k29EntryText(574, 0x1a2bL, pixels));
    }

    @Test
    void prePublishEntryRecordsMissingAsNa() {
        assertEquals("574:0x1a2b:NA:no-readback",
                Discrim1494PresentProbe.k29EntryText(574, 0x1a2bL, null));
        assertEquals("574:0x1a2b:NA:no-readback",
                Discrim1494PresentProbe.k29EntryText(574, 0x1a2bL, new int[0]));
    }

    @Test
    void prePublishEntryFullBlackIsFullCount() {
        int[] pixels = {0xFF000000, 0xFF000000};
        assertEquals("37:0x9:2/2",
                Discrim1494PresentProbe.k29EntryText(37, 0x9L, pixels));
    }
}
