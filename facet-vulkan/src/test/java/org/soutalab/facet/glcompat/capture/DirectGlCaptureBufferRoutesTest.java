package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #449 split owner: the map/unmap route answers live in
 * {@code DirectGlCaptureBufferRoutes}. An invalid map range answers GL's NULL
 * (0) rather than a clamped mapping, and unmapping a name with no native
 * buffer is the mirror flush, which answers true. The entry's named wrappers
 * agree with the owner on those seats.
 */
final class DirectGlCaptureBufferRoutesTest {

    @Test
    void invalidRangeMapAnswersNull() {
        assertEquals(0L, DirectGlCaptureBufferRoutes.mapBuffer(0, true, -1L, 16L, 0));
        assertEquals(0L, DirectGlCaptureEntry.mapNamedBufferRoute(0, true, -1L, 16L, 0));
    }

    @Test
    void unmapOfNameWithoutNativeBufferAnswersTrue() {
        assertTrue(DirectGlCaptureBufferRoutes.unmapBuffer(0));
        assertTrue(DirectGlCaptureEntry.unmapNamedBufferRoute(0));
    }
}
