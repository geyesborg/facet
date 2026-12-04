package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hal.SlabAllocator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the per-site slab census accounting (R2 slab-exhaustion seat hunt, 2026-12-04): a site whose
 * allocations are not matched by releases must show a growing live count/bytes in the summary, and a
 * balanced site must read live=0, so the next s7sf leg can name the leaking site from the pool
 * summary alone.
 */
class SlabSiteCensusContractTest {

    @Test
    void leakingSiteShowsGrowingLiveBalancedSiteReadsZero() throws Exception {
        java.lang.reflect.Constructor<?> ctor = Class.forName(
                "org.soutalab.facet.vulkan.hal.SlabAllocator$SiteCensus")
                .getDeclaredConstructor();
        ctor.setAccessible(true);
        Object census = ctor.newInstance();
        java.lang.reflect.Method alloc = census.getClass().getDeclaredMethod(
                "noteAllocate", String.class, long.class);
        java.lang.reflect.Method release = census.getClass().getDeclaredMethod(
                "noteRelease", String.class, long.class);
        java.lang.reflect.Method liveCount = census.getClass().getDeclaredMethod(
                "liveCount", String.class);
        java.lang.reflect.Method liveBytes = census.getClass().getDeclaredMethod(
                "liveBytes", String.class);
        java.lang.reflect.Method summary = census.getClass().getDeclaredMethod("summary");
        alloc.setAccessible(true);
        release.setAccessible(true);
        liveCount.setAccessible(true);
        liveBytes.setAccessible(true);
        summary.setAccessible(true);

        // The R2 shape: one 4 KiB allocation per refusal cycle, never released.
        for (int i = 0; i < 25; i++) {
            alloc.invoke(census, "hostBuffer:LeakySite", 4096L);
        }
        // A balanced site: every allocation released.
        for (int i = 0; i < 10; i++) {
            alloc.invoke(census, "hostBuffer:BalancedSite", 8192L);
            release.invoke(census, "hostBuffer:BalancedSite", 8192L);
        }

        assertEquals(25L, liveCount.invoke(census, "hostBuffer:LeakySite"));
        assertEquals(25L * 4096L, liveBytes.invoke(census, "hostBuffer:LeakySite"));
        assertEquals(0L, liveCount.invoke(census, "hostBuffer:BalancedSite"));
        assertEquals(0L, liveBytes.invoke(census, "hostBuffer:BalancedSite"));
        assertEquals(0L, liveCount.invoke(census, "hostBuffer:NeverSeen"));
        String text = (String) summary.invoke(census);
        assertTrue(text.contains("hostBuffer:LeakySite:live=25,liveBytes=102400,allocs=25,releases=0"),
                text);
        assertTrue(text.contains("hostBuffer:BalancedSite:live=0,liveBytes=0,allocs=10,releases=10"),
                text);
    }

    @Test
    void allocatorExposesSiteCensusSummary() throws Exception {
        assertEquals(String.class, SlabAllocator.class.getMethod("siteCensusSummary").getReturnType());
        assertEquals(String.class, SlabAllocator.SlabAllocation.class.getMethod("site").getReturnType());
    }
}
