package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for {@link Discrim1494PresentProbe#classify}: the present-identity
 * classification a #1494 discrimination leg reads to separate a present-side seat
 * (the present served an image the frame never drew into) from a draw-side seat
 * (the present served the drawn image and it was still black). Executes the pure
 * production decision, no device required.
 */
class Discrim1494PresentProbeContractTest {

    @Test
    void classifyNamesTheBorrowedImageWhenBorrowIsLive() {
        assertEquals("BORROWED", Discrim1494PresentProbe.classify(
                0x2ccL, 0x2ccL, 0x2ccL, 0x240L));
    }

    @Test
    void classifyNamesTheOwnedImageWhenThePresentServesItDirectly() {
        // The pause-open hazard shape: no borrow on the present, and the served
        // image is the owned frame image rather than the drawn colour image.
        assertEquals("OWNED", Discrim1494PresentProbe.classify(
                0x240L, 0L, 0x2ccL, 0x240L));
    }

    @Test
    void classifyNamesTheFrameColourImageOnTheComposedPresent() {
        assertEquals("FRAME_COLOR", Discrim1494PresentProbe.classify(
                0x2ccL, 0L, 0x2ccL, 0x240L));
    }

    @Test
    void classifyNamesAnUnrelatedImageAsOther() {
        assertEquals("OTHER", Discrim1494PresentProbe.classify(
                0x999L, 0x2ccL, 0x2ccL, 0x240L));
    }

    @Test
    void classifyNamesNoImageAsNone() {
        assertEquals("NONE", Discrim1494PresentProbe.classify(
                0L, 0x2ccL, 0x2ccL, 0x240L));
    }

    @Test
    void classifyIgnoresZeroHandlesForBorrowedAndOwned() {
        // A zero borrowed/owned handle must not claim a real presented image.
        assertEquals("FRAME_COLOR", Discrim1494PresentProbe.classify(
                0x2ccL, 0L, 0x2ccL, 0L));
    }
}
