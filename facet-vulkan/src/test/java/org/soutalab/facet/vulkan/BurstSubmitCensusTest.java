package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies the issue #1878 burst-window census (v2 semantics): batches fold
 * into counters over a 30 s window, exactly one {@code FACET_BURST_CENSUS}
 * line is produced per window (at its close, or early on the device-lost
 * path), the batch that crosses a window boundary is counted into the fresh
 * window, never the closed one, the window's present count is the
 * actual-present counter's ({@code QueueAccess.presentsIssued()}) delta
 * across the window, and {@code timelineAllocations} is the window delta of
 * the frame timeline's {@code lastAllocatedValue()} - so batches pre-valued
 * before {@code submitBatch} are counted too. The census is a device-free
 * extraction with an injected clock, so this test executes the production
 * code path.
 */
class BurstSubmitCensusTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void accumulatesCountersAndClosesTheWindowAtThirtySeconds() {
        BurstSubmitCensus census = new BurstSubmitCensus();
        // Window 0 opens at t=0 anchored at presents=100, lastAllocated=2000;
        // both batches land inside it, so no line yet. By t=10 s the present
        // counter reaches 101 and lastAllocated reaches 2016.
        assertNull(census.noteBatch(0L, 6, 1, 4, 100L, 2000L, 2015L, 2, 1, 1, 1, 2));
        // The batch at t=10 s crosses the 5 s sub-window boundary, so it
        // first emits sub-window 0 (holding only the t=0 batch, counted
        // before this batch joins the fresh sub-window).
        assertEquals("FACET_BURST_SUBCENSUS window=0 sub=0 windowMs=10000 closedBy=schedule"
                + " batches=1 entries=6 frame=1 deferred=4 presents=0"
                + " timelineAllocations=0 lastTimelineValue=2015"
                + " content{T=2 U=1 R=1 G=1 none=2}",
                census.noteBatch(10L * SECOND, 3, 1, 2, 101L, 2016L, 2016L, 0, 0, 0, 1, 2));
        // The batch at t=31 s closes window 0 (its own counts belong to window 1).
        String closed = census.noteBatch(31L * SECOND, 1, 1, 0, 101L, 2017L, 0L, 0, 0, 0, 1, 0);
        assertEquals("FACET_BURST_CENSUS window=0 windowMs=31000 closedBy=schedule"
                + " batches=2 entries=9 frame=2 deferred=6 presents=1"
                + " timelineAllocations=16 lastTimelineValue=2016"
                + " content{T=2 U=1 R=1 G=2 none=4}", closed);
        // Window 1 holds only the crossing batch; losing the device inside it
        // emits that window's line, marked as the device-lost close, with the
        // deltas taken at the loss (presents now 102, lastAllocated now 2017).
        String lost = census.noteDeviceLost(35L * SECOND, 102L, 2017L);
        assertEquals("FACET_BURST_CENSUS window=1 windowMs=4000 closedBy=deviceLost"
                + " batches=1 entries=1 frame=1 deferred=0 presents=1"
                + " timelineAllocations=1 lastTimelineValue=0"
                + " content{T=0 U=0 R=0 G=1 none=0}", lost);
    }

    @Test
    void preValuedBatchesStillCountTowardTimelineAllocations() {
        BurstSubmitCensus census = new BurstSubmitCensus();
        // Every batch arrives already carrying a timeline value (allocated on
        // a pre-submitBatch route), so submitBatch allocates nothing itself;
        // the lastAllocated delta must still report all three allocations.
        // Presents flow on a route with no present-accompanying submit; the
        // actual-present counter delta must still report them.
        assertNull(census.noteBatch(0L, 2, 1, 1, 40L, 500L, 501L, 0, 0, 0, 1, 1));
        // Exactly at the sub-window end the previous sub-window closes,
        // with the same boundary rule as the window itself.
        assertEquals("FACET_BURST_SUBCENSUS window=0 sub=0 windowMs=5000 closedBy=schedule"
                + " batches=1 entries=2 frame=1 deferred=1 presents=0"
                + " timelineAllocations=0 lastTimelineValue=501"
                + " content{T=0 U=0 R=0 G=1 none=1}",
                census.noteBatch(5L * SECOND, 2, 1, 1, 42L, 502L, 502L, 0, 0, 0, 1, 1));
        assertNull(census.noteBatch(9L * SECOND, 2, 1, 1, 43L, 503L, 503L, 0, 0, 0, 1, 1));
        String closed = census.noteBatch(31L * SECOND, 1, 0, 1, 43L, 503L, 0L, 0, 0, 0, 0, 1);
        assertEquals("FACET_BURST_CENSUS window=0 windowMs=31000 closedBy=schedule"
                + " batches=3 entries=6 frame=3 deferred=3 presents=3"
                + " timelineAllocations=3 lastTimelineValue=503"
                + " content{T=0 U=0 R=0 G=3 none=3}", closed);
    }

    @Test
    void deviceLostSealsTheWindowAndIsSilentWithoutOne() {
        BurstSubmitCensus census = new BurstSubmitCensus();
        assertNull(census.noteDeviceLost(0L, 0L, 0L));
        assertNull(census.noteBatch(0L, 2, 0, 2, 0L, 0L, 0L, 1, 0, 0, 0, 1));
        assertEquals("FACET_BURST_CENSUS window=0 windowMs=5000 closedBy=deviceLost"
                + " batches=1 entries=2 frame=0 deferred=2 presents=0"
                + " timelineAllocations=0 lastTimelineValue=0"
                + " content{T=1 U=0 R=0 G=0 none=1}", census.noteDeviceLost(5L * SECOND, 0L, 0L));
        // Sealed: a second loss report has no window to close, and the next
        // batch opens window 1 rather than resurrecting window 0's counters.
        assertNull(census.noteDeviceLost(6L * SECOND, 0L, 0L));
        assertNull(census.noteBatch(7L * SECOND, 1, 0, 1, 0L, 0L, 0L, 0, 0, 0, 0, 1));
        assertEquals("FACET_BURST_CENSUS window=1 windowMs=1000 closedBy=deviceLost"
                + " batches=1 entries=1 frame=0 deferred=1 presents=0"
                + " timelineAllocations=0 lastTimelineValue=0"
                + " content{T=0 U=0 R=0 G=0 none=1}", census.noteDeviceLost(8L * SECOND, 0L, 0L));
    }

    @Test
    void batchExactlyAtTheWindowEndClosesThePreviousWindow() {
        BurstSubmitCensus census = new BurstSubmitCensus();
        assertNull(census.noteBatch(0L, 1, 0, 1, 0L, 0L, 0L, 0, 0, 0, 0, 1));
        String closed = census.noteBatch(BurstSubmitCensus.WINDOW_NANOS, 1, 0, 1, 0L,
                0L, 0L, 0, 0, 0, 0, 1);
        assertEquals("FACET_BURST_CENSUS window=0 windowMs=30000 closedBy=schedule"
                + " batches=1 entries=1 frame=0 deferred=1 presents=0"
                + " timelineAllocations=0 lastTimelineValue=0"
                + " content{T=0 U=0 R=0 G=0 none=1}", closed);
    }

    @Test
    void subwindowsPartitionTheWindowAndResetWithIt() {
        BurstSubmitCensus census = new BurstSubmitCensus();
        assertNull(census.noteBatch(0L, 4, 1, 3, 10L, 100L, 101L, 1, 0, 0, 1, 2));
        // Sub-window 0 holds only the t=0 batch; the t=6 batch joins sub 1.
        assertEquals("FACET_BURST_SUBCENSUS window=0 sub=0 windowMs=6000 closedBy=schedule"
                + " batches=1 entries=4 frame=1 deferred=3 presents=0"
                + " timelineAllocations=0 lastTimelineValue=101"
                + " content{T=1 U=0 R=0 G=1 none=2}",
                census.noteBatch(6L * SECOND, 2, 1, 1, 12L, 103L, 103L, 0, 1, 0, 1, 0));
        // Sub-window 1 holds only the t=6 batch; its deltas are taken from
        // the snapshots at its own boundaries (presents 10->12 is not its
        // delta: the anchor is the previous sub-window's last note, 10,
        // and the last note inside sub 1 is the t=6 snapshot itself).
        assertEquals("FACET_BURST_SUBCENSUS window=0 sub=1 windowMs=6000 closedBy=schedule"
                + " batches=1 entries=2 frame=1 deferred=1 presents=2"
                + " timelineAllocations=3 lastTimelineValue=103"
                + " content{T=0 U=1 R=0 G=1 none=0}",
                census.noteBatch(12L * SECOND, 1, 0, 1, 12L, 103L, 0L, 0, 0, 0, 0, 1));
        // The window line at t=31 still reports the whole 30 s window; the
        // un-emitted remainder (sub-windows 2+) is the window line minus
        // the emitted sub-window lines, as the class header documents.
        assertEquals("FACET_BURST_CENSUS window=0 windowMs=31000 closedBy=schedule"
                + " batches=3 entries=7 frame=2 deferred=5 presents=2"
                + " timelineAllocations=3 lastTimelineValue=103"
                + " content{T=1 U=1 R=0 G=2 none=3}",
                census.noteBatch(31L * SECOND, 1, 0, 1, 12L, 103L, 0L, 0, 0, 0, 0, 1));
        // After the window reset the sub-window index restarts at 0.
        assertEquals("FACET_BURST_SUBCENSUS window=1 sub=0 windowMs=6000 closedBy=schedule"
                + " batches=1 entries=1 frame=0 deferred=1 presents=0"
                + " timelineAllocations=0 lastTimelineValue=0"
                + " content{T=0 U=0 R=0 G=0 none=1}",
                census.noteBatch(37L * SECOND, 1, 0, 1, 12L, 103L, 0L, 0, 0, 0, 0, 1));
    }

    @Test
    void subFormatterRendersTheLineShape() {
        assertEquals("FACET_BURST_SUBCENSUS window=3 sub=1 windowMs=4980 closedBy=schedule"
                + " batches=40 entries=80 frame=4 deferred=76 presents=4"
                + " timelineAllocations=40 lastTimelineValue=440"
                + " content{T=3 U=2 R=1 G=4 none=70}",
                BurstSubmitCensus.formatSubCensus(3L, 1L, 4980L, "schedule", 40L, 80L, 4L,
                        76L, 4L, 40L, 440L, 3L, 2L, 1L, 4L, 70L));
    }

    @Test
    void formatterRendersTheLineShape() {
        assertEquals("FACET_BURST_CENSUS window=3 windowMs=29876 closedBy=schedule"
                + " batches=2015 entries=4030 frame=20 deferred=3990 presents=20"
                + " timelineAllocations=2015 lastTimelineValue=2015"
                + " content{T=120 U=45 R=6 G=20 none=3800}",
                BurstSubmitCensus.formatCensus(3L, 29876L, "schedule", 2015L, 4030L, 20L,
                        3990L, 20L, 2015L, 2015L, 120L, 45L, 6L, 20L, 3800L));
    }
}
