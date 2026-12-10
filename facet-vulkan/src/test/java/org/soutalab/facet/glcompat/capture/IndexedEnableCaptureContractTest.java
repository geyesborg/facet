package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-1164: glEnablei/glDisablei/glIsEnabledi shared the scalar SEM_ENABLE routing, so
 * the index was dropped and glEnablei(GL_BLEND, 1) turned blend on for every buffer.
 */
class IndexedEnableCaptureContractTest {

    private static final int GL_BLEND = 0x0BE2;

    @Test
    void indexedEnableDoesNotMoveScalarSeatAboveZero() {
        boolean blendBefore = NativeRasterState.current().blendEnabled();
        try {
            DirectGlCaptureEntry.setCapability(GL_BLEND, false);
            DirectGlCaptureEntry.setCapabilityIndexed(GL_BLEND, 1, true);
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 1));
            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0));
            assertFalse(NativeRasterState.current().blendEnabled(),
                    "index 1 must not move the scalar blend seat");
            assertEquals(1, DirectGlCaptureEntry.getIntegerIndexed(GL_BLEND, 1));
            assertEquals(0, DirectGlCaptureEntry.getIntegerIndexed(GL_BLEND, 0));
            DirectGlCaptureEntry.setCapability(GL_BLEND, true); // broadcast
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 2));
            DirectGlCaptureEntry.setCapabilityIndexed(GL_BLEND, 0, false);
            assertFalse(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 0));
            assertTrue(DirectGlCaptureEntry.sharedEnabledIndexed(GL_BLEND, 1),
                    "disabling buffer 0 keeps the broadcast for other indices");
        } finally {
            DirectGlCaptureEntry.setCapability(GL_BLEND, blendBefore);
        }
    }
}
