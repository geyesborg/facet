package org.soutalab.facet.forge.mixin.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Particle bulk-quad colour packing contract: the bulk write in the particle
 * fast path must pack the same bytes {@code BufferBuilder.color} (the slow
 * path in the same method) packs, clamping each channel to 0..255 instead of
 * wrapping it with {@code & 0xFF}.
 */
final class ParticleColourPackContractTest {

    @Test
    void inRangeChannelsPackVerbatim() {
        assertEquals(0xFFFF7F00, ParticleMixin.facet$packColour(0.0f, 0.5f, 1.0f, 1.0f));
        assertEquals(0, ParticleMixin.facet$packColour(0.0f, 0.0f, 0.0f, 0.0f));
    }

    @Test
    void outOfRangeChannelsClampInsteadOfWrapping() {
        assertEquals(0xFF0000FF, ParticleMixin.facet$packColour(1.5f, 0.0f, 0.0f, 1.0f),
                "red 1.5 clamps to 255, not the wrapped 126");
        assertEquals(0xFF000000, ParticleMixin.facet$packColour(-0.5f, 0.0f, 0.0f, 1.0f),
                "red -0.5 clamps to 0, not the wrapped 129");
        assertEquals(0xFFFFFFFF, ParticleMixin.facet$packColour(2.0f, 3.0f, 4.0f, 5.0f));
    }
}
