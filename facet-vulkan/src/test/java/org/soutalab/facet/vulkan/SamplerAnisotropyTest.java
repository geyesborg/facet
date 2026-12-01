package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BH-32's mapping contract: a recorded {@code GL_TEXTURE_MAX_ANISOTROPY_EXT} request
 * resolves to the sampler pair that honours it - clamped to the device limit, enabled
 * only when the device was created with the feature, and byte-identical to the
 * historical configuration (disabled, 1.0) for the OFF / 1x requests every texture
 * carries by default.
 */
class SamplerAnisotropyTest {

    @Test
    void offAndOneXRequestsResolveToTheHistoricalConfiguration() {
        for (float requested : new float[] {0.0f, 0.5f, 1.0f, Float.NaN}) {
            SamplerAnisotropy.Resolved resolved = SamplerAnisotropy.resolve(requested, true, 16.0f);
            assertFalse(resolved.enabled(), "request " + requested + " must not enable anisotropy");
            assertEquals(1.0f, resolved.maxAnisotropy(),
                    "request " + requested + " keeps the neutral maxAnisotropy the samplers were built with");
            assertFalse(resolved.wantedButUnsupported(),
                    "request " + requested + " asked for nothing, so nothing went unserved");
        }
    }

    @Test
    void requestsAboveOneEnableUpToTheDeviceLimit() {
        SamplerAnisotropy.Resolved four = SamplerAnisotropy.resolve(4.0f, true, 16.0f);
        assertTrue(four.enabled());
        assertEquals(4.0f, four.maxAnisotropy());

        SamplerAnisotropy.Resolved clamped = SamplerAnisotropy.resolve(16.0f, true, 8.0f);
        assertTrue(clamped.enabled());
        assertEquals(8.0f, clamped.maxAnisotropy(),
                "a request past the device limit is clamped to it, not refused");

        SamplerAnisotropy.Resolved fractional = SamplerAnisotropy.resolve(2.5f, true, 16.0f);
        assertTrue(fractional.enabled());
        assertEquals(2.5f, fractional.maxAnisotropy(),
                "GL's parameter is a float and the record keeps the rounded value; the mapping does not quantise");
    }

    @Test
    void aDeviceLimitAtOrBelowOneServesNothing() {
        SamplerAnisotropy.Resolved resolved = SamplerAnisotropy.resolve(8.0f, true, 1.0f);
        assertFalse(resolved.enabled());
        assertEquals(1.0f, resolved.maxAnisotropy());
        assertFalse(resolved.wantedButUnsupported(),
                "the feature is enabled; the limit itself is the reason, which is not the unsupported fact");
    }

    @Test
    void featureAbsentDisablesAndReportsTheUnservedRequest() {
        SamplerAnisotropy.Resolved resolved = SamplerAnisotropy.resolve(8.0f, false, 16.0f);
        assertFalse(resolved.enabled(), "no feature, no anisotropy - and no exception");
        assertEquals(1.0f, resolved.maxAnisotropy());
        assertTrue(resolved.wantedButUnsupported(),
                "the request is named as unserved so the seat can count it instead of dropping it silently");

        long before = SamplerAnisotropy.wantedButUnsupported();
        SamplerAnisotropy.noteWantedButUnsupported();
        assertEquals(before + 1, SamplerAnisotropy.wantedButUnsupported(),
                "the unserved fact is counted on the surface a census reads");
    }

    @Test
    void anEffectiveValueFromAnotherSeatAppliesVerbatim() {
        SamplerAnisotropy.Resolved enabled = SamplerAnisotropy.ofEffective(4.0f);
        assertTrue(enabled.enabled());
        assertEquals(4.0f, enabled.maxAnisotropy());

        SamplerAnisotropy.Resolved off = SamplerAnisotropy.ofEffective(1.0f);
        assertFalse(off.enabled());
        assertEquals(1.0f, off.maxAnisotropy());
    }
}
