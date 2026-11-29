package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The always-on tier of {@link VulkanDisplayListCensus}: per-list replay/cancel counts that are recorded whether
 * or not the gated census is enabled.
 * <p>
 * The gate exists because the full census was measured at 2.9% of the client thread, but it left the 2026-11-29
 * entity/TE photo leg unable to join the compile side to the replay side per list. These tests pin the tier that
 * replaced the guesswork: counting happens with the gate off, non-positive ids are unknown rather than filed, and
 * the summary falls back to the flat join when the gated tier has nothing.
 */
class DisplayListCensusFlatContractTest {

    // Ids no other test in this module replays, so the shared static counters cannot collide.
    private static final int LIST_A = 61011;
    private static final int LIST_B = 61012;

    @Test
    void flatCountsAreRecordedWithTheGateOff() {
        // The premise of the tier: in a test JVM neither the property nor periodic logs are on.
        assertFalse(VulkanDisplayListCensus.enabled(), "gate premise");
        int replays = VulkanDisplayListCensus.flatReplaysFor(LIST_A);
        int cancelled = VulkanDisplayListCensus.flatCancelledFor(LIST_A);
        VulkanDisplayListCensus.replay(LIST_A);
        VulkanDisplayListCensus.replay(LIST_A);
        VulkanDisplayListCensus.replay(LIST_A);
        VulkanDisplayListCensus.cancelled(LIST_A);
        VulkanDisplayListCensus.cancelled(LIST_A);
        assertEquals(replays + 3, VulkanDisplayListCensus.flatReplaysFor(LIST_A), "replays");
        assertEquals(cancelled + 2, VulkanDisplayListCensus.flatCancelledFor(LIST_A), "cancelled");
    }

    @Test
    void nonPositiveIdsAreUnknownNotFiled() {
        long unknown = VulkanDisplayListCensus.flatUnknownReplays();
        long total = VulkanDisplayListCensus.flatTotalReplays();
        VulkanDisplayListCensus.replay(0);
        VulkanDisplayListCensus.replay(-1);
        assertEquals(unknown + 2, VulkanDisplayListCensus.flatUnknownReplays(), "unknown");
        assertEquals(total + 2, VulkanDisplayListCensus.flatTotalReplays(), "total still counts them");
        assertEquals(0, VulkanDisplayListCensus.flatReplaysFor(0), "0 is not a list identity");
        assertEquals(0, VulkanDisplayListCensus.flatReplaysFor(-1), "-1 is not a list identity");
    }

    @Test
    void summaryFallsBackToTheFlatJoin() {
        VulkanDisplayListCensus.replay(LIST_B);
        VulkanDisplayListCensus.replay(LIST_B);
        // One of the two replays was taken over natively, one reached the GL body: the pair is the summary's join.
        VulkanDisplayListCensus.cancelled(LIST_B);
        String summary = VulkanDisplayListCensus.summary();
        assertTrue(summary.contains("flat total="), summary);
        assertTrue(summary.contains(LIST_B + ":2/1"), summary);
        assertTrue(summary.contains("notDrawn["), summary);
        assertTrue(summary.contains(LIST_B + ":1/uncaptured"), summary);
    }
}
