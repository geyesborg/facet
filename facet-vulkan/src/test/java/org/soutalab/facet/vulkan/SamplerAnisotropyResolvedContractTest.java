package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frozen {@link SamplerAnisotropy.Resolved} triple must agree with itself: the
 * sampler seats copy {@code enabled} and {@code maxAnisotropy} verbatim into
 * {@code VkSamplerCreateInfo}, so an enabled pair at or below 1.0 (or non-finite),
 * a disabled pair carrying anything but exactly 1.0, or a pair claiming to be both
 * enabled and unserved is a state {@code resolve} / {@code ofEffective} never
 * produce and no seat can honour.
 */
class SamplerAnisotropyResolvedContractTest {

    @Test
    void inconsistentTriplesAreRefusedNamingTheField() {
        for (float bad : new float[] {0.0f, 0.5f, 1.0f, Float.NaN,
                Float.POSITIVE_INFINITY}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> new SamplerAnisotropy.Resolved(true, bad, false),
                    "enabled with maxAnisotropy " + bad);
            assertTrue(e.getMessage().contains("maxAnisotropy"), e.getMessage());
        }
        for (float bad : new float[] {0.0f, 0.5f, 2.0f, Float.NaN,
                Float.POSITIVE_INFINITY}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> new SamplerAnisotropy.Resolved(false, bad, false),
                    "disabled with maxAnisotropy " + bad);
            assertTrue(e.getMessage().contains("maxAnisotropy"), e.getMessage());
            assertThrows(IllegalArgumentException.class,
                    () -> new SamplerAnisotropy.Resolved(false, bad, true),
                    "unserved with maxAnisotropy " + bad);
        }
        IllegalArgumentException both = assertThrows(IllegalArgumentException.class,
                () -> new SamplerAnisotropy.Resolved(true, 4.0f, true));
        assertTrue(both.getMessage().contains("wantedButUnsupported"), both.getMessage());
    }

    @Test
    void everyShapeTheResolversProduceStaysAccepted() {
        assertEquals(new SamplerAnisotropy.Resolved(false, 1.0f, false),
                SamplerAnisotropy.resolve(1.0f, true, 16.0f));
        assertEquals(new SamplerAnisotropy.Resolved(false, 1.0f, true),
                SamplerAnisotropy.resolve(8.0f, false, 16.0f));
        assertEquals(new SamplerAnisotropy.Resolved(true, 2.5f, false),
                SamplerAnisotropy.resolve(2.5f, true, 16.0f));
        assertEquals(new SamplerAnisotropy.Resolved(true, 8.0f, false),
                SamplerAnisotropy.resolve(16.0f, true, 8.0f));
        assertEquals(new SamplerAnisotropy.Resolved(true, 4.0f, false),
                SamplerAnisotropy.ofEffective(4.0f));
        assertEquals(new SamplerAnisotropy.Resolved(false, 1.0f, false),
                SamplerAnisotropy.ofEffective(1.0f));
    }
}
