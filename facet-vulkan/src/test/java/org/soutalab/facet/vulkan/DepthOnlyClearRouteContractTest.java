package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The classification behind the depth-only main clear route census (q-facet-v040-0769).
 * <p>
 * JourneyMap's minimap confinement is one individual clear - depth only (mask 0x100), issued with
 * clear depth 0.0 - inside a stream of colour+depth frame clears. The census that separates its
 * route (carried by the queue, refused to the pending latch, applied in a pass, applied at an
 * acquire) keys on exactly this predicate, so a mask that also names colour or stencil must not
 * enter it: it would price the frame-start clear as the plane clear and the leg would separate
 * nothing.
 */
class DepthOnlyClearRouteContractTest {

    @Test
    void depthAloneIsDepthOnly() {
        assertTrue(Lane2ImmediateRecorder.facet$isDepthOnlyClear(0x0100));
    }

    @Test
    void colourAndDepthIsNotDepthOnly() {
        assertFalse(Lane2ImmediateRecorder.facet$isDepthOnlyClear(0x4100));
    }

    @Test
    void colourAloneIsNotDepthOnly() {
        assertFalse(Lane2ImmediateRecorder.facet$isDepthOnlyClear(0x4000));
    }

    @Test
    void stencilAloneIsNotDepthOnly() {
        assertFalse(Lane2ImmediateRecorder.facet$isDepthOnlyClear(0x0400));
    }

    @Test
    void depthPlusStencilIsNotDepthOnly() {
        assertFalse(Lane2ImmediateRecorder.facet$isDepthOnlyClear(0x0500));
    }

    @Test
    void emptyMaskIsNotDepthOnly() {
        assertFalse(Lane2ImmediateRecorder.facet$isDepthOnlyClear(0));
    }
}
