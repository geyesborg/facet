package org.soutalab.facet.core.geometry;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The WATER-02 alpha-carry pins: the terrain vertex colour's alpha is the baked quad's
 * vertex-colour alpha byte (FaceBakery writes 255; Forge's BakedFluid writes the fluid
 * colour's alpha; a mod baker may write any value), carried - not hardcoded to opaque -
 * through both terrain records. Axis: {@code PackedAxisQuad} word 0 bits 24..31. General:
 * the {@code GeneralQuad} shade word's second byte (bits 8..15). Neither record changes
 * size: the bytes were spare in both layouts.
 */
class TerrainVertexAlphaContractTest {

    @Test
    void packedAxisQuadCarriesAlphaInWord0TopByte() {
        PackedAxisQuad quad = PackedAxisQuad.of(
                3, 17, 9, 2, true,
                12, 5, 123456,
                40, 41, 15, 7, 200,
                10, 20, 30, PackedAxisQuad.FLAG_TINT_PRESENT, 128);
        assertEquals(128, quad.alpha());
        assertEquals(128, (quad.word0() >>> 24) & 0xFF);
        // The pre-existing word-0 fields are undisturbed by the alpha byte.
        assertEquals(3, quad.minX());
        assertEquals(17, quad.minY());
        assertEquals(9, quad.minZ());
        assertEquals(2, quad.axis());
        assertEquals(200, quad.shade());
    }

    @Test
    void packedAxisQuadDefaultsToOpaqueAndRoundTrips() {
        PackedAxisQuad legacy = PackedAxisQuad.of(
                1, 2, 3, 1, false, 16, 16, 7, 0, 0, 3, 4, 255, 0, 0, 0, 0);
        assertEquals(PackedAxisQuad.NO_ALPHA, legacy.alpha());
        assertEquals(255, PackedAxisQuad.NO_ALPHA);
        PackedAxisQuad translucent = PackedAxisQuad.of(
                1, 2, 3, 1, false, 16, 16, 7, 0, 0, 3, 4, 255, 0, 0, 0, 0, 64);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(PackedAxisQuad.BYTE_SIZE);
            translucent.writeTo(segment, 0L);
            assertEquals(translucent, PackedAxisQuad.readFrom(segment, 0L));
            assertEquals(64, PackedAxisQuad.readFrom(segment, 0L).alpha());
        }
        assertThrows(IllegalArgumentException.class, () -> PackedAxisQuad.of(
                0, 0, 0, 0, false, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 256));
    }

    @Test
    void generalQuadCarriesAlphaInShadeWordSecondByte() {
        float[] positions = {0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f};
        GeneralQuad quad = new GeneralQuad(positions, 7, 3, 0, 0,
                GeneralQuad.FULL_SPRITE_UV_PACKED, 153, 128);
        assertEquals(153, quad.shade());
        assertEquals(128, quad.alpha());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(GeneralQuad.BYTE_SIZE);
            quad.writeTo(segment, 0L);
            assertEquals(153 | (128 << 8), segment.get(ValueLayout.JAVA_INT,
                    GeneralQuad.SHADE_OFFSET));
            GeneralQuad back = GeneralQuad.readFrom(segment, 0L);
            assertEquals(quad, back);
            assertEquals(153, back.shade());
            assertEquals(128, back.alpha());
        }
    }

    @Test
    void generalQuadDefaultsToOpaqueAndRejectsOutOfRangeAlpha() {
        float[] positions = new float[12];
        assertEquals(GeneralQuad.NO_ALPHA,
                new GeneralQuad(positions, 7, 3, 0, 0, GeneralQuad.FULL_SPRITE_UV_PACKED, 200)
                        .alpha());
        assertEquals(255, GeneralQuad.NO_ALPHA);
        assertThrows(IllegalArgumentException.class, () -> new GeneralQuad(
                positions, 7, 3, 0, 0, GeneralQuad.FULL_SPRITE_UV_PACKED, 200, -1));
        assertNotEquals(
                new GeneralQuad(positions, 7, 3, 0, 0, GeneralQuad.FULL_SPRITE_UV_PACKED, 200, 128),
                new GeneralQuad(positions, 7, 3, 0, 0, GeneralQuad.FULL_SPRITE_UV_PACKED, 200, 129));
    }
}
