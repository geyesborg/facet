package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The resolved LOD triple is a frozen contract: {@code resolve} documents
 * {@code minLod} never above {@code maxLod}, both at or above the base level,
 * and a bias within the device limit, but the record itself accepted any
 * triple, so a directly constructed value could hand Vulkan a range it
 * refuses. The sibling {@code SamplerAnisotropy.Resolved} already guards its
 * documented invariants the same way.
 */
class SamplerLodRangeResolvedContractTest {

    @Test
    void refusesARangeVulkanWouldRefuse() {
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerLodRange.Resolved(2.0f, 1.0f, 0.0f),
                "minLod above maxLod");
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerLodRange.Resolved(-1.0f, 4.0f, 0.0f),
                "minLod below the base level");
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerLodRange.Resolved(Float.NaN, 4.0f, 0.0f),
                "NaN minLod");
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerLodRange.Resolved(0.0f, Float.POSITIVE_INFINITY, 0.0f),
                "infinite maxLod is not a resolved reach");
        assertThrows(IllegalArgumentException.class,
                () -> new SamplerLodRange.Resolved(0.0f, 4.0f, Float.NaN),
                "NaN mipLodBias");
    }

    @Test
    void resolvedValuesStillConstruct() {
        SamplerLodRange.Resolved historical = SamplerLodRange.resolve(4,
                SamplerLodRange.MIN_LOD_DEFAULT, SamplerLodRange.MAX_LOD_DEFAULT,
                SamplerLodRange.LOD_BIAS_DEFAULT, 15.0f);
        assertEquals(0.0f, historical.minLod());
        assertEquals(4.0f, historical.maxLod());
        assertEquals(0.0f, historical.mipLodBias());

        SamplerLodRange.Resolved pinned = new SamplerLodRange.Resolved(2.0f, 2.0f, -1.5f);
        assertEquals(2.0f, pinned.minLod());
        assertEquals(2.0f, pinned.maxLod());
        assertEquals(-1.5f, pinned.mipLodBias());
    }
}
