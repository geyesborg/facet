package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 0 of the guiBatch seat analysis (facet-guibatch-seat-0515, q-facet-v040-2576): the offer
 * path's brackets carry GUI-scoped parallels, and the two sections no bracket held - the entry
 * checks ({@code offEntry}) and the slow path's group open ({@code offGroupOpen}) - are named.
 * The contract, executed against the production bracket path: an off* bracket opened while the
 * {@code gui} bracket is open also opens its {@code gui}-prefixed twin, one opened outside it does
 * not, and a redundant close (the timed wrapper's finally closing {@code offEntry} after the body
 * already closed it) leaves the next frame's brackets intact.
 */
class FramePassTimingsGuiOfferParallelsTest {

    @Test
    void guiParallelsOpenOnlyInsideTheGuiBracket() {
        String previousSplit = System.getProperty("facet.vulkan.passSplit");
        String previousMaster = System.getProperty("facet.validation");
        try {
            System.setProperty("facet.vulkan.passSplit", "true");
            System.setProperty("facet.validation", "true");
            long guiGroupOpenBefore = FramePassTimings.passBeginCalls("guiOffGroupOpen");
            long guiEntryBefore = FramePassTimings.passBeginCalls("guiOffEntry");
            long groupOpenBefore = FramePassTimings.passBeginCalls("offGroupOpen");

            FramePassTimings.beginFrame();
            FramePassTimings.begin("gui");
            FramePassTimings.beginUnclassified("offEntry");
            FramePassTimings.endUnclassified("offEntry");
            // The wrapper's finally closes offEntry a second time; it must be a no-op.
            FramePassTimings.endUnclassified("offEntry");
            FramePassTimings.beginUnclassified("offGroupOpen");
            FramePassTimings.endUnclassified("offGroupOpen");
            FramePassTimings.end("gui");
            FramePassTimings.endFrame();

            FramePassTimings.beginFrame();
            FramePassTimings.beginUnclassified("offGroupOpen");
            FramePassTimings.endUnclassified("offGroupOpen");
            FramePassTimings.endFrame();

            assertEquals(groupOpenBefore + 2, FramePassTimings.passBeginCalls("offGroupOpen"),
                    "both frames open the frame-wide group-open bracket");
            assertEquals(guiGroupOpenBefore + 1, FramePassTimings.passBeginCalls("guiOffGroupOpen"),
                    "only the in-gui frame opens the GUI parallel");
            assertEquals(guiEntryBefore + 1, FramePassTimings.passBeginCalls("guiOffEntry"),
                    "the entry bracket's GUI parallel opens inside the gui bracket");

            String inside = FramePassTimings.insideSummary();
            assertTrue(inside.contains("offGroupOpen(inside world)"),
                    "the INSIDE line names offGroupOpen, got: " + inside);
            assertTrue(inside.contains("guiOffGroupOpen(inside world)"),
                    "the INSIDE line names guiOffGroupOpen, got: " + inside);
            assertTrue(inside.contains("offEntry(inside world)"),
                    "the INSIDE line names offEntry, got: " + inside);
        } finally {
            restore("facet.vulkan.passSplit", previousSplit);
            restore("facet.validation", previousMaster);
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
