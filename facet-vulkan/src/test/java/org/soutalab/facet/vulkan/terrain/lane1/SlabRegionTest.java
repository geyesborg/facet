package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlabRegionTest {

    @Test
    void firstFitAndAlignment() {
        SlabRegion region = new SlabRegion(1024);
        long a = region.allocate(100, 16);
        assertEquals(0L, a);
        long b = region.allocate(100, 256);
        assertEquals(256L, b);
        assertEquals(200L, region.usedBytes());
    }

    @Test
    void nonPowerOfTwoAlignmentLandsOnRecordBoundaries() {
        // The general slab's record stride is 80 (GeneralQuad with UVs): ranges must start on
        // multiples of 80 even when the free run does not.
        SlabRegion region = new SlabRegion(1024);
        long a = region.allocate(100, 16);
        assertEquals(0L, a);
        long b = region.allocate(80, 80);
        assertEquals(160L, b);
        long c = region.allocate(160, 80);
        assertEquals(240L, c);
    }

    @Test
    void deferredFreeBecomesReusableOnlyAfterCollection() {
        SlabRegion region = new SlabRegion(256);
        long a = region.allocate(256, 16);
        assertEquals(0L, a);
        assertEquals(-1L, region.allocate(16, 16));
        region.releaseDeferred(a, 256, 7L);
        assertEquals(-1L, region.allocate(16, 16), "release is deferred until the timeline passes");
        region.collectCompleted(6L);
        assertEquals(-1L, region.allocate(16, 16), "timeline 6 has not passed the release at 7");
        region.collectCompleted(7L);
        assertEquals(0L, region.allocate(256, 16));
    }

    @Test
    void freedNeighboursCoalesce() {
        SlabRegion region = new SlabRegion(512);
        long a = region.allocate(128, 16);
        long b = region.allocate(128, 16);
        long c = region.allocate(128, 16);
        region.releaseDeferred(a, 128, 1L);
        region.releaseDeferred(b, 128, 1L);
        region.releaseDeferred(c, 128, 1L);
        region.collectCompleted(1L);
        assertEquals(0L, region.allocate(512, 16), "three neighbour frees coalesce into the full run");
    }

    @Test
    void mixedTimelineCollectionKeepsUncompletedReleasesPending() {
        // earlyS7 rank 4: collectCompleted removes completed entries by swapping the
        // tail into the freed slot, so the pending list's order is not preserved;
        // what must be preserved is the SET of still-pending releases and the exact
        // free-run layout the completed ones produce.
        SlabRegion region = new SlabRegion(512);
        long a = region.allocate(128, 16);
        long b = region.allocate(128, 16);
        long c = region.allocate(128, 16);
        long d = region.allocate(128, 16);
        region.releaseDeferred(a, 128, 3L);
        region.releaseDeferred(b, 128, 1L);
        region.releaseDeferred(c, 128, 2L);
        region.releaseDeferred(d, 128, 1L);
        region.collectCompleted(1L);
        assertEquals(2, region.pendingFreeCount(), "the releases at 2 and 3 stay pending");
        assertEquals(256L, region.freeBytes());
        assertEquals(b, region.allocate(128, 16), "first fit takes the lowest free run");
        assertEquals(d, region.allocate(128, 16));
        assertEquals(-1L, region.allocate(128, 16), "a and c are still held by their timelines");
        region.collectCompleted(3L);
        assertEquals(0, region.pendingFreeCount());
        assertEquals(a, region.allocate(128, 16), "a's run is reusable once its timeline passes");
        assertEquals(c, region.allocate(128, 16), "c's run likewise (b's live range separates them)");
        assertEquals(512L, region.usedBytes());
    }

    @Test
    void fragmentationIsHonest() {
        SlabRegion region = new SlabRegion(384);
        long a = region.allocate(128, 16);
        region.allocate(128, 16);
        region.releaseDeferred(a, 128, 1L);
        region.collectCompleted(1L);
        assertTrue(region.freeBytes() >= 128L);
        assertEquals(-1L, region.allocate(256, 16), "no single run fits 256");
    }
}
