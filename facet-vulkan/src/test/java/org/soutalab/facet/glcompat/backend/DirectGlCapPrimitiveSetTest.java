package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.RenderStateKey;

/**
 * The tracked GL capability sets are primitive: {@code stateKey()} probes six
 * caps on every direct-GL draw and {@code pushExtendedState()} two more, and
 * every GL cap enum sits above the {@code Integer} cache, so the boxed
 * {@code HashSet} form paid a hash/equals probe per cap per draw. These tests
 * execute the production tracker: the scalar/indexed enable semantics answer
 * exactly as before, and the per-draw reader set stays inside a tight
 * allocation bound.
 */
final class DirectGlCapPrimitiveSetTest {

    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_SCISSOR_TEST = 0x0C11;
    private static final int GL_STENCIL_TEST = 0x0B90;
    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;

    @Test
    void scalarAndIndexedCapSemanticsAreUnchanged() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;

        assertFalse(tracker.getBoolean(GL_BLEND));
        assertFalse(tracker.isEnabledIndexed(GL_BLEND, 0));
        assertFalse(tracker.isEnabledIndexed(GL_BLEND, 3));

        // A scalar enable broadcasts to every index and clears exceptions.
        tracker.enable(GL_BLEND);
        assertTrue(tracker.getBoolean(GL_BLEND));
        assertTrue(tracker.isEnabledIndexed(GL_BLEND, 0));
        assertTrue(tracker.isEnabledIndexed(GL_BLEND, 3));

        // An indexed disable is an exception for that index only; index 0 is
        // the scalar seat.
        tracker.disablei(GL_BLEND, 3);
        assertTrue(tracker.isEnabledIndexed(GL_BLEND, 0));
        assertFalse(tracker.isEnabledIndexed(GL_BLEND, 3));
        assertTrue(tracker.isEnabledIndexed(GL_BLEND, 2));
        tracker.enablei(GL_BLEND, 3);
        assertTrue(tracker.isEnabledIndexed(GL_BLEND, 3));

        // A fresh scalar disable clears the broadcast and the exceptions.
        tracker.disable(GL_BLEND);
        assertFalse(tracker.getBoolean(GL_BLEND));
        assertFalse(tracker.isEnabledIndexed(GL_BLEND, 3));

        // Indexed enable at 0 lands in the scalar seat without broadcasting.
        tracker.enablei(GL_DEPTH_TEST, 0);
        assertTrue(tracker.getBoolean(GL_DEPTH_TEST));
        assertFalse(tracker.isEnabledIndexed(GL_DEPTH_TEST, 1));
        tracker.disablei(GL_DEPTH_TEST, 0);
        assertFalse(tracker.getBoolean(GL_DEPTH_TEST));

        // Negative indices answer false and record nothing.
        tracker.enablei(GL_BLEND, -1);
        assertFalse(tracker.isEnabledIndexed(GL_BLEND, -1));
        assertFalse(tracker.getBoolean(GL_BLEND));
    }

    @Test
    void perDrawCapReadersStayInsideTheAllocationBound() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.enable(GL_BLEND);
        tracker.enable(GL_DEPTH_TEST);
        tracker.enable(GL_STENCIL_TEST);
        tracker.enable(GL_SCISSOR_TEST);
        tracker.enable(GL_COLOR_LOGIC_OP);
        tracker.enable(GL_CULL_FACE);
        tracker.disablei(GL_BLEND, 3);

        // Warm the JIT and the set internals before measuring.
        long warm = 0;
        for (int i = 0; i < 20_000; i++) {
            warm += readerRound(tracker);
        }
        assertTrue(warm > 0);

        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().threadId();
        long before = mx.getThreadAllocatedBytes(tid);
        long sum = 0;
        int rounds = 100_000;
        for (int i = 0; i < rounds; i++) {
            sum += readerRound(tracker);
        }
        long allocated = mx.getThreadAllocatedBytes(tid) - before;

        // Six enabled caps read back through getBoolean, plus
        // isEnabledIndexed(blend,2)=1 and isEnabledIndexed(blend,3)=0.
        // stateKey() itself is asserted once below, outside the measured
        // round: it returns a fresh RenderStateKey record by design, and
        // that record is not the cap-probe seat under test.
        assertEquals((long) rounds * 7, sum);
        int key = 1 | (1 << 1) | (1 << 2) | (1 << 3) | (1 << 4) | (1 << 5)
                | (RenderStateKey.CULL_BACK << 6)
                | (RenderStateKey.POLYGON_FILL << 8) | (0xF << 10);
        assertEquals(key, tracker.stateKey().value());
        assertTrue(allocated < 64 * 1024,
                "per-draw cap readers allocated " + allocated + " bytes over "
                        + rounds + " rounds");
    }

    private static int readerRound(DirectGlStateTracker tracker) {
        // The six cap probes stateKey() makes per draw, through the public
        // boolean reader, plus the two indexed probes.
        return (tracker.getBoolean(GL_BLEND) ? 1 : 0)
                + (tracker.getBoolean(GL_DEPTH_TEST) ? 1 : 0)
                + (tracker.getBoolean(GL_STENCIL_TEST) ? 1 : 0)
                + (tracker.getBoolean(GL_SCISSOR_TEST) ? 1 : 0)
                + (tracker.getBoolean(GL_COLOR_LOGIC_OP) ? 1 : 0)
                + (tracker.getBoolean(GL_CULL_FACE) ? 1 : 0)
                + (tracker.isEnabledIndexed(GL_BLEND, 2) ? 1 : 0)
                + (tracker.isEnabledIndexed(GL_BLEND, 3) ? 1 : 0);
    }
}
