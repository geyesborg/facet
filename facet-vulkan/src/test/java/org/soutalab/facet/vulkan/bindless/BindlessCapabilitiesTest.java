package org.soutalab.facet.vulkan.bindless;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The bindless compatibility tiers: the pure evaluation that decides whether a device gets
 * the full 4096-slot array, a capped array sized to its update-after-bind limits, or the
 * per-texture fallback. No device is needed - the function is deliberately pure.
 */
class BindlessCapabilitiesTest {

    private static BindlessCapabilities allFeatures(long perStageSampled, long perSetSampled,
                                                    long perStageSamplers, long perSetSamplers) {
        return BindlessCapabilities.evaluate(true, true, true, true, true,
                perStageSampled, perSetSampled, perStageSamplers, perSetSamplers);
    }

    @Test
    void fullTierWhenEveryLimitReachesCapacityPlusHeadroom() {
        long fullMin = BindlessTextureTable.CAPACITY + BindlessCapabilities.NON_ARRAY_SAMPLER_HEADROOM;
        BindlessCapabilities caps = allFeatures(fullMin, 8192, fullMin, 16384);
        assertEquals(BindlessCapabilities.Tier.FULL, caps.tier());
        assertEquals(BindlessTextureTable.CAPACITY, caps.effectiveCapacity());
        assertTrue(caps.supported());
    }

    @Test
    void exact4096LimitCapsBelow4096ToPreserveNonArrayHeadroom() {
        BindlessCapabilities caps = allFeatures(4096, 4096, 4096, 4096);
        assertEquals(BindlessCapabilities.Tier.CAPPED, caps.tier());
        assertEquals(4096 - BindlessCapabilities.NON_ARRAY_SAMPLER_HEADROOM, caps.effectiveCapacity(),
                "non-array sets sharing the pipeline layout keep headroom below the device limit");
        assertTrue(caps.supported());
    }

    @Test
    void cappedTierSizesToTheSmallestLimitMinusHeadroom() {
        BindlessCapabilities caps = allFeatures(2048, 4096, 1024, 4096);
        assertEquals(BindlessCapabilities.Tier.CAPPED, caps.tier());
        assertEquals(1024 - BindlessCapabilities.NON_ARRAY_SAMPLER_HEADROOM, caps.effectiveCapacity(),
                "the sampler per-stage limit minus non-array headroom binds");
        assertTrue(caps.supported());
    }

    @Test
    void disabledBelowTheMinimumUsableCapacityPlusHeadroom() {
        long justBelow = BindlessCapabilities.MIN_USABLE_CAPACITY
                + BindlessCapabilities.NON_ARRAY_SAMPLER_HEADROOM - 1;
        BindlessCapabilities caps = allFeatures(4096 + 64, 4096 + 64, 4096 + 64, justBelow);
        assertEquals(BindlessCapabilities.Tier.DISABLED, caps.tier());
        assertEquals(0, caps.effectiveCapacity());
        assertFalse(caps.supported());
    }

    @Test
    void disabledWhenAnyFeatureBitIsMissing() {
        assertEquals(BindlessCapabilities.Tier.DISABLED,
                BindlessCapabilities.evaluate(false, true, true, true, true, 4096, 4096, 4096, 4096).tier(),
                "non-uniform indexing is required");
        assertEquals(BindlessCapabilities.Tier.DISABLED,
                BindlessCapabilities.evaluate(true, false, true, true, true, 4096, 4096, 4096, 4096).tier(),
                "runtime descriptor arrays are required");
        assertEquals(BindlessCapabilities.Tier.DISABLED,
                BindlessCapabilities.evaluate(true, true, false, true, true, 4096, 4096, 4096, 4096).tier(),
                "sampled-image update-after-bind is required");
        assertEquals(BindlessCapabilities.Tier.DISABLED,
                BindlessCapabilities.evaluate(true, true, true, false, true, 4096, 4096, 4096, 4096).tier(),
                "partially-bound is required");
        assertEquals(BindlessCapabilities.Tier.DISABLED,
                BindlessCapabilities.evaluate(true, true, true, true, false, 4096, 4096, 4096, 4096).tier(),
                "update-unused-while-pending is required");
    }

    @Test
    void unsignedLimitsAboveIntRangeDoNotWrapNegative() {
        long huge = 0xFFFF_FFFFL;
        BindlessCapabilities caps = allFeatures(huge, huge, huge, huge);
        assertEquals(BindlessCapabilities.Tier.FULL, caps.tier());
        assertEquals(BindlessTextureTable.CAPACITY, caps.effectiveCapacity());
    }

    @Test
    void tableRejectsCapacityOutsideItsRange() {
        try {
            new BindlessTextureTable(BindlessTextureTable.CAPACITY + 1);
            throw new AssertionError("capacity above CAPACITY must be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        BindlessTextureTable capped = new BindlessTextureTable(256);
        assertEquals(256, capped.capacity());
    }
}
