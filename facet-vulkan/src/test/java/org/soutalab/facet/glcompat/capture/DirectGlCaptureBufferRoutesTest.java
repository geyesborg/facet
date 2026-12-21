package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #449 split owner: the map/unmap, clear, readback and copy
 * route answers live in {@code DirectGlCaptureBufferRoutes}. An invalid map range answers GL's NULL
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
    void clearReadCopyOnEmptySeatsAreNoOps() {
        // Name 0, a non-zero clear value and empty ranges all refuse quietly,
        // and the entry's named wrappers agree with the owner on those seats.
        DirectGlCaptureBufferRoutes.clearBuffer(0, 0L, 16L, 0L);
        DirectGlCaptureBufferRoutes.clearBuffer(7, 0L, 16L, 1L);
        DirectGlCaptureEntry.clearBufferRoute(7, true, 0L, 16L, 1L);
        DirectGlCaptureBufferRoutes.readBuffer(0, 0L, 16L, 1L);
        DirectGlCaptureBufferRoutes.readBuffer(7, -1L, 16L, 1L);
        DirectGlCaptureEntry.readNamedBufferRoute(0, 0L, 16L, 1L);
        DirectGlCaptureBufferRoutes.copyBuffer(0, 7, 0L, 0L, 16L);
        DirectGlCaptureBufferRoutes.copyBuffer(7, 8, 0L, 0L, 0L);
        DirectGlCaptureEntry.copyNamedBufferRoute(0, 7, 0L, 0L, 16L);
    }

    @Test
    void unmapOfNameWithoutNativeBufferAnswersTrue() {
        assertTrue(DirectGlCaptureBufferRoutes.unmapBuffer(0));
        assertTrue(DirectGlCaptureEntry.unmapNamedBufferRoute(0));
    }
}
