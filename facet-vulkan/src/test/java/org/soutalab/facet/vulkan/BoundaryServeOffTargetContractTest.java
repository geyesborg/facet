package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1880: Xaero's minimap and World Map drew black because, while the
 * coalesced main pass was open, groups queued for the bound off-target
 * framebuffer got no window at the mod's own binds and were served at the
 * frame boundary - after the composite sampling that framebuffer. The
 * FACET_1880B leg measured the short-circuit returning with COMBINE4 tiles
 * queued for the bound target and the composite drawing with
 * ownerQueued=19-21. The predicate pins exactly the shape that must close
 * the coalesced pass and serve the bound target first.
 */
class BoundaryServeOffTargetContractTest {

    @Test
    void coalescedMainWithQueuedBoundOffTargetServesBeforeSampling() {
        assertTrue(Lane2ImmediateRecorder.facet$serveBoundOffTargetBeforeSample(
                false, true, true, true, false),
                "the measured #1880 shape: not deferred, in pass, coalesced main open,"
                        + " groups queued for the bound target, bound is not the active target");
    }

    @Test
    void everyOtherShapeKeepsTheExistingFlush() {
        assertFalse(Lane2ImmediateRecorder.facet$serveBoundOffTargetBeforeSample(
                true, true, true, true, false), "deferred frame: the deferred path owns ordering");
        assertFalse(Lane2ImmediateRecorder.facet$serveBoundOffTargetBeforeSample(
                false, false, true, true, false), "no pass open: the window branch already serves");
        assertFalse(Lane2ImmediateRecorder.facet$serveBoundOffTargetBeforeSample(
                false, true, false, true, false), "pass is not the coalesced main pass");
        assertFalse(Lane2ImmediateRecorder.facet$serveBoundOffTargetBeforeSample(
                false, true, true, false, false), "nothing queued for the bound target");
        assertFalse(Lane2ImmediateRecorder.facet$serveBoundOffTargetBeforeSample(
                false, true, true, true, true), "bound target is the active target: in-pass draw serves it");
    }
}
