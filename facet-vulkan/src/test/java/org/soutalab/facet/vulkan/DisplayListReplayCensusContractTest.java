package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The replay census's naming rules (0.3 harvest S5-T01, the census half), against the always-on tier
 * of {@link VulkanDisplayListCensus} - the tier a leg reads when the gated census slept.
 * <p>
 * The 0.3 census was an {@code int[512]} indexed by list name, so it recorded nothing for the lists
 * every measured run actually replays (vanilla's model renderers take ids in the hundred-thousands).
 * The current flat tier files ids below its array bound per list and counts the rest as overflow -
 * never as silence: the summary carries the overflow figure, so a run whose lists are all above the
 * bound still reads as a run that replayed, with its totals named. A non-positive id is not a list
 * identity (0 is "nothing compiled", -1 is the game's "never built") and is filed as unknown, never
 * under a key of its own. Assertions are deltas: the counters are process-wide.
 */
class DisplayListReplayCensusContractTest {

    /** A model list id: above the flat tier's bound, in the range every measured run uses. */
    private static final int MODEL_LIST = 110278;
    /** An ordinary in-bound id no other test in this module replays. */
    private static final int PLAIN_LIST = 62013;

    @Test
    void aHighListIdIsCountedAndNamedAsOverflow() {
        long total = VulkanDisplayListCensus.flatTotalReplays();
        VulkanDisplayListCensus.replay(MODEL_LIST);
        assertEquals(total + 1, VulkanDisplayListCensus.flatTotalReplays(),
                "a replay above the flat bound is still counted in the total");
        assertEquals(0, VulkanDisplayListCensus.flatReplaysFor(MODEL_LIST),
                "and not filed under a per-list key the tier cannot hold");
        String summary = VulkanDisplayListCensus.summary();
        assertTrue(summary.contains("overflow="),
                "the summary names the overflow rather than reading as a run that replayed nothing; got: "
                        + summary);
    }

    @Test
    void theSentinelIsNotALostDraw() {
        long unknown = VulkanDisplayListCensus.flatUnknownReplays();
        long total = VulkanDisplayListCensus.flatTotalReplays();
        VulkanDisplayListCensus.replay(-1);
        VulkanDisplayListCensus.replay(0);
        assertEquals(unknown + 2, VulkanDisplayListCensus.flatUnknownReplays(),
                "the -1 sentinel and 0 have their own count, apart from any list");
        assertEquals(total + 2, VulkanDisplayListCensus.flatTotalReplays(), "the totals still add up");
        assertEquals(0, VulkanDisplayListCensus.flatReplaysFor(-1), "-1 is not a list identity");
        assertEquals(0, VulkanDisplayListCensus.flatReplaysFor(0), "0 is not a list identity");
    }

    @Test
    void theSummaryNamesItsTotalsNeverABareNone() {
        VulkanDisplayListCensus.replay(PLAIN_LIST);
        String summary = VulkanDisplayListCensus.summary();
        assertFalse(summary.equals("none"),
                "'none' is what a dead census prints as well as a quiet run; the totals have to be readable");
        assertTrue(summary.contains("flat total=" + VulkanDisplayListCensus.flatTotalReplays()),
                "the summary names the replay total; got: " + summary);
    }
}
