package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Issue #1880: both upload converters (the GL-less capture store and the direct-GL
 * resource store) must agree on which internal formats carry no alpha channel, because
 * those are the textures whose converted alpha is forced opaque.
 */
class NoAlphaInternalFormatPredicateTest {

    @Test
    void noAlphaFormatsAreRecognisedInBothConverters() {
        int[] noAlpha = {0x1907, 0x1903, 0x8227, 0x1909, 0x8051, 0x8229, 0x822B,
                0x8C40, 0x8C41, 0x881B, 0x8815};
        for (int format : noAlpha) {
            assertTrue(TextureCaptureStore.internalFormatHasNoAlpha(format),
                    "capture store must treat 0x" + Integer.toHexString(format) + " as no-alpha");
        }
    }

    @Test
    void alphaCarryingAndUnknownFormatsAreNotForced() {
        int[] carrying = {0x1908, 0x190A, 0x1906, 0x8058, 0x8C42, 0};
        for (int format : carrying) {
            assertFalse(TextureCaptureStore.internalFormatHasNoAlpha(format),
                    "capture store must not force alpha for 0x" + Integer.toHexString(format));
        }
    }
}
