package org.soutalab.facet.vulkan;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.K21FragmentCapture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K22 drain-seat fix (PREREG-K22, issue #1494
 * comment 7857311809). Unlike the K21 contract test, this does not match
 * source strings: it executes the audit snapshot call chain and pins that
 * (1) the registered drain hook runs inside the snapshot, before the K21
 * text is computed, so drained counts land in that snapshot's text;
 * (2) capture notes accumulate the per-interval maximum instead of
 * overwriting; (3) the snapshot resets the interval, so the next snapshot
 * without a new drain reads the defaults again.
 */
class Discrim1494K22ContractTest {

    @AfterEach
    void clearHook() {
        Discrim1494PresentProbe.registerK21DrainHook(null);
        Discrim1494PresentProbe.snapshotK21AuditText();
    }

    @Test
    void snapshotDrainsBeforeComputingText() {
        List<String> order = new ArrayList<>();
        Discrim1494PresentProbe.registerK21DrainHook(() -> {
            order.add("drain");
            Discrim1494PresentProbe.applyK21Capture(new K21FragmentCapture.Counts(7, 3, 2, 1, 5));
        });
        String text = Discrim1494PresentProbe.snapshotK21AuditText();
        assertEquals(List.of("drain"), order, "the audit snapshot must invoke the drain hook");
        assertTrue(text.contains("k21FragN=7"), "drained fragN must land in this snapshot: " + text);
        assertTrue(text.contains("k21TexelBlack=3"), "drained texelBlack must land: " + text);
        assertTrue(text.contains("k21OutBlack=5"), "drained outBlack must land: " + text);
    }

    @Test
    void captureAccumulatesPerIntervalMaximum() {
        Discrim1494PresentProbe.registerK21DrainHook(() -> {
            Discrim1494PresentProbe.applyK21Capture(new K21FragmentCapture.Counts(9, 4, 0, 0, 8));
            // A later drain of a not-yet-completed buffer reads low; it must
            // not erase the interval's earlier reading (PREREG-K22 item 2).
            Discrim1494PresentProbe.applyK21Capture(new K21FragmentCapture.Counts(1, 0, 6, 0, 2));
        });
        String text = Discrim1494PresentProbe.snapshotK21AuditText();
        assertTrue(text.contains("k21FragN=9"), "fragN keeps the interval maximum: " + text);
        assertTrue(text.contains("k21TexelBlack=4"), "texelBlack keeps the maximum: " + text);
        assertTrue(text.contains("k21FragColorBlack=6"), "fragColorBlack keeps the maximum: " + text);
        assertTrue(text.contains("k21OutBlack=8"), "outBlack keeps the maximum: " + text);
    }

    @Test
    void snapshotResetsInterval() {
        Discrim1494PresentProbe.registerK21DrainHook(() ->
                Discrim1494PresentProbe.applyK21Capture(new K21FragmentCapture.Counts(5, 5, 5, 5, 5)));
        String first = Discrim1494PresentProbe.snapshotK21AuditText();
        assertTrue(first.contains("k21FragN=5"), "first snapshot carries the drain: " + first);
        Discrim1494PresentProbe.registerK21DrainHook(null);
        String second = Discrim1494PresentProbe.snapshotK21AuditText();
        assertTrue(second.contains("k21FragN=0"),
                "after the snapshot reset, an interval with no drain reads the defaults: " + second);
    }
}
