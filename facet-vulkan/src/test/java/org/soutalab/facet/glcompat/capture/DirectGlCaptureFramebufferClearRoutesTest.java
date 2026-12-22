package org.soutalab.facet.glcompat.capture;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the #449 split owner of the {@code glClearBuffer*} routes: the
 * refusal seats (no installed entry, a null clear value, a target the route does
 * not own) stay quiet and never reach the entry's clear latch, and the entry's
 * wrappers agree with the owner on those seats.
 */
final class DirectGlCaptureFramebufferClearRoutesTest {

    @Test
    void clearBufferfvRefusalSeatsStayQuiet() {
        AtomicInteger recorded = new AtomicInteger();
        // Null value: refused before the value address is ever read.
        DirectGlCaptureFramebufferClearRoutes.clearBufferfv(0x1800, 0, 0L, mask -> recorded.incrementAndGet());
        // No recorder (no installed entry): refused even with a value address.
        DirectGlCaptureFramebufferClearRoutes.clearBufferfv(0x1800, 0, 1L, null);
        // GL_STENCIL is not an fv target: the value address is never read.
        DirectGlCaptureFramebufferClearRoutes.clearBufferfv(0x1802, 0, 1L, mask -> recorded.incrementAndGet());
        assertEquals(0, recorded.get());
    }

    @Test
    void clearBufferIvAndUivDelegateToTheFvRefusals() {
        AtomicInteger recorded = new AtomicInteger();
        DirectGlCaptureFramebufferClearRoutes.clearBufferiv(0x1800, 0, 0L, mask -> recorded.incrementAndGet());
        DirectGlCaptureFramebufferClearRoutes.clearBufferuiv(0x1800, 0, 0L, mask -> recorded.incrementAndGet());
        assertEquals(0, recorded.get());
    }

    @Test
    void clearBufferfiRefusalSeatsStayQuiet() {
        AtomicInteger recorded = new AtomicInteger();
        // Not GL_DEPTH_STENCIL: refused.
        DirectGlCaptureFramebufferClearRoutes.clearBufferfi(0x1800, 0, 0.5f, 0, mask -> recorded.incrementAndGet());
        // No recorder: refused even on the depth/stencil target.
        DirectGlCaptureFramebufferClearRoutes.clearBufferfi(0x84F9, 0, 0.5f, 0, null);
        assertEquals(0, recorded.get());
    }

    @Test
    void entryWrappersAgreeOnTheRefusalSeats() {
        // No entry is installed in the test seat, so the wrappers hand a null
        // recorder to the owner and every refusal above stays quiet there too.
        DirectGlCaptureEntry.clearBufferfvRoute(0x1802, 0, 1L);
        DirectGlCaptureEntry.clearBufferivRoute(0x1800, 0, 0L);
        DirectGlCaptureEntry.clearBufferuivRoute(0x1800, 0, 0L);
        DirectGlCaptureEntry.clearBufferfiRoute(0x1800, 0, 0.5f, 0);
    }
}
