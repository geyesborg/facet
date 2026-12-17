package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The LOD-range mapping contract: recorded {@code GL_TEXTURE_MIN_LOD} /
 * {@code GL_TEXTURE_MAX_LOD} / {@code GL_TEXTURE_LOD_BIAS} requests resolve to the sampler
 * triple that honours them - narrowing the mirror's reach but never widening it, keeping
 * {@code minLod <= maxLod}, clamping the bias to the device limit, and byte-identical to the
 * historical configuration (0, reach, 0) for the GL initial values every texture carries
 * by default.
 */
class SamplerLodRangeTest {

    private static final float DEVICE_BIAS = 15.0f;

    private static SamplerLodRange.Resolved range(int reach, float min, float max) {
        return SamplerLodRange.resolve(reach, min, max, SamplerLodRange.LOD_BIAS_DEFAULT, DEVICE_BIAS);
    }

    private static SamplerLodRange.Resolved bias(float bias, float deviceLimit) {
        return SamplerLodRange.resolve(4, SamplerLodRange.MIN_LOD_DEFAULT, SamplerLodRange.MAX_LOD_DEFAULT, bias,
                deviceLimit);
    }

    @Test
    void defaultsResolveToTheHistoricalSampler() {
        for (int reach : new int[] {0, 1, 4}) {
            SamplerLodRange.Resolved resolved = range(reach, SamplerLodRange.MIN_LOD_DEFAULT,
                    SamplerLodRange.MAX_LOD_DEFAULT);
            assertEquals(0.0f, resolved.minLod(), "reach " + reach + " keeps minLod 0");
            assertEquals((float) reach, resolved.maxLod(), "reach " + reach + " keeps maxLod = reach");
            assertEquals(0.0f, resolved.mipLodBias(), "reach " + reach + " keeps bias 0");
        }
    }

    @Test
    void aRecordedMaxNarrowsTheReachButNeverWidensIt() {
        assertEquals(0.0f, range(4, SamplerLodRange.MIN_LOD_DEFAULT, 0.0f).maxLod(),
                "GL_TEXTURE_MAX_LOD 0 samples the base level only");
        assertEquals(2.0f, range(4, SamplerLodRange.MIN_LOD_DEFAULT, 2.0f).maxLod());
        assertEquals(1.0f, range(1, SamplerLodRange.MIN_LOD_DEFAULT, 1000.0f).maxLod(),
                "a max past the reach must not read levels the mirror does not hold");
    }

    @Test
    void aRecordedMinRaisesMinLodAndClampsAtTheEffectiveMax() {
        SamplerLodRange.Resolved raised = range(4, 1.0f, SamplerLodRange.MAX_LOD_DEFAULT);
        assertEquals(1.0f, raised.minLod());
        assertEquals(4.0f, raised.maxLod());

        SamplerLodRange.Resolved pastReach = range(4, 9.0f, SamplerLodRange.MAX_LOD_DEFAULT);
        assertEquals(4.0f, pastReach.minLod(), "a min past the reach clamps to it, not to an undefined level");
        assertEquals(4.0f, pastReach.maxLod());

        SamplerLodRange.Resolved pastMax = range(4, 2.0f, 1.0f);
        assertEquals(1.0f, pastMax.minLod(), "Vulkan requires minLod <= maxLod");
        assertEquals(1.0f, pastMax.maxLod());
    }

    @Test
    void aNegativeMaxResolvesToTheBaseLevel() {
        SamplerLodRange.Resolved resolved = range(4, SamplerLodRange.MIN_LOD_DEFAULT, -3.0f);
        assertEquals(0.0f, resolved.maxLod());
        assertEquals(0.0f, resolved.minLod());
    }

    @Test
    void aNegativeReachIsTreatedAsZero() {
        SamplerLodRange.Resolved resolved = range(-1, SamplerLodRange.MIN_LOD_DEFAULT,
                SamplerLodRange.MAX_LOD_DEFAULT);
        assertEquals(0.0f, resolved.minLod());
        assertEquals(0.0f, resolved.maxLod());
    }

    @Test
    void nanRequestsFallBackAsSpecified() {
        SamplerLodRange.Resolved resolved = SamplerLodRange.resolve(3, Float.NaN, Float.NaN, Float.NaN,
                DEVICE_BIAS);
        assertEquals(0.0f, resolved.minLod(), "NaN min resolves to 0");
        assertEquals(3.0f, resolved.maxLod(), "NaN max resolves to the reach");
        assertEquals(0.0f, resolved.mipLodBias(), "NaN bias resolves to 0");

        assertEquals(0.0f, SamplerLodRange.resolve(-2, 1.0f, Float.NaN, 0.0f, DEVICE_BIAS).maxLod(),
                "NaN max with a negative reach resolves to 0");
    }

    @Test
    void theBiasPassesWithinTheDeviceLimitAndClampsToIt() {
        assertEquals(2.0f, bias(2.0f, DEVICE_BIAS).mipLodBias());
        assertEquals(-1.0f, bias(-1.0f, DEVICE_BIAS).mipLodBias());
        assertEquals(15.0f, bias(40.0f, DEVICE_BIAS).mipLodBias(), "clamped to +maxSamplerLodBias");
        assertEquals(-15.0f, bias(-40.0f, DEVICE_BIAS).mipLodBias(), "clamped to -maxSamplerLodBias");
    }

    @Test
    void anUnreadDeviceLimitServesNoBias() {
        assertEquals(0.0f, bias(2.0f, 0.0f).mipLodBias(), "a limit of 0 (never read) zeroes the bias");
        assertEquals(0.0f, bias(2.0f, Float.NaN).mipLodBias());
        assertEquals(0.0f, bias(-2.0f, -1.0f).mipLodBias());
    }

    @Test
    void theBiasDoesNotMoveTheRange() {
        SamplerLodRange.Resolved resolved = bias(3.0f, DEVICE_BIAS);
        assertEquals(0.0f, resolved.minLod());
        assertEquals(4.0f, resolved.maxLod());
    }
}
