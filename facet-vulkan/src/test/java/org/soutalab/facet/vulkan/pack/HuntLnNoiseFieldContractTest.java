package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The generated noise field is sized by the pack's declared resolution
 * (hunt H3-05 evidence 5): the generator is parameterized by side length,
 * so a pack declaring {@code noiseTextureResolution = 512} gets a 512 field,
 * not the fixed 256 field the executor used to generate.
 */
class HuntLnNoiseFieldContractTest {

    @Test
    void proceduralNoiseFieldFollowsTheDeclaredSide() {
        assertEquals(64 * 64 * 4, PackTextures.proceduralNoiseRgba(64).length);
        assertEquals(256 * 256 * 4, PackTextures.proceduralNoiseRgba(256).length);
        assertEquals(512 * 512 * 4, PackTextures.proceduralNoiseRgba(512).length);
        // The field is a fixed-seed xorshift stream: identical at the same
        // size on every run, and the first texels do not collapse to a constant.
        byte[] first = PackTextures.proceduralNoiseRgba(64);
        byte[] second = PackTextures.proceduralNoiseRgba(64);
        assertEquals(first[0], second[0]);
        assertEquals(first[100], second[100]);
        assertNotEquals(first[0], first[1]);
    }
}
