package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pacing switch's per-frame {@code System.getProperty} walk is latched (PERF-SCOUT6
 * F-2b, 2026-12-07): {@code pacingEnabled()} re-resolves at most once per
 * {@link FacetFramePacing#SWITCH_RECHECK_NANOS}, and a settings override push dirties the
 * latch so it is honoured on the next call, not at the cadence.
 */
class PacingSwitchLatchTest {

    @Test
    void theFirstResolutionIsAlwaysDueAndLaterOnesWaitOutTheCadence() {
        long cadence = FacetFramePacing.SWITCH_RECHECK_NANOS;
        assertTrue(FacetFramePacing.facet$switchRecheckDue(0L, 123L));
        assertFalse(FacetFramePacing.facet$switchRecheckDue(1_000L, 1_000L + cadence - 1L));
        assertTrue(FacetFramePacing.facet$switchRecheckDue(1_000L, 1_000L + cadence));
    }

    @Test
    void anOverridePushIsHonouredOnTheNextCall() {
        String previous = System.getProperty("facet.vulkan.paceToRefresh");
        try {
            System.clearProperty("facet.vulkan.paceToRefresh");
            FacetFramePacing.facet$resetForTest();
            assertTrue(FacetFramePacing.pacingEnabled(),
                    "no property and no override: the shipping default paces");

            FacetFramePacing.setPacingEnabledOverride(Boolean.FALSE);
            assertFalse(FacetFramePacing.pacingEnabled(),
                    "an override push must dirty the latch, not wait out the cadence");

            FacetFramePacing.setPacingEnabledOverride(null);
            assertTrue(FacetFramePacing.pacingEnabled(),
                    "withdrawing the override restores the default on the next call");
        } finally {
            FacetFramePacing.setPacingEnabledOverride(null);
            if (previous == null) System.clearProperty("facet.vulkan.paceToRefresh");
            else System.setProperty("facet.vulkan.paceToRefresh", previous);
            FacetFramePacing.facet$resetForTest();
        }
    }
}
