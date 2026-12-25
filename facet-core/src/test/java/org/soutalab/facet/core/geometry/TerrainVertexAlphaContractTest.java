package org.soutalab.facet.core.geometry;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The WATER-02 alpha-carry pins: the terrain vertex colour's alpha is the baked quad's
 * vertex-colour alpha byte (FaceBakery writes 255; Forge's BakedFluid writes the fluid
 * colour's alpha; a mod baker may write any value), carried - not hardcoded to opaque -
 * through both terrain records. Axis: {@code PackedAxisQuad}, split placement - the
 * alpha byte's low seven bits ride in word 3's flags byte (bits 25..31) and its top bit
 * at word 0 bit 29, beside the 12-bit texture cells whose high bits hold word 0 bits
 * 21..28. General: the {@code GeneralQuad} shade word's second byte (bits 8..15).
 * Neither record changes size.
 */
class TerrainVertexAlphaContractTest {

    @Test
    void packedAxisQuadCarriesAlphaSplitAcrossWord3FlagsAndWord0Bit29() {
        PackedAxisQuad quad = PackedAxisQuad.of(
                3, 17, 9, 2, true,
                12, 5, 123456,
                40, 41, 15, 7, 200,
                10, 20, 30, PackedAxisQuad.FLAG_TINT_PRESENT, 128);
        assertEquals(128, quad.alpha());
        // Alpha 128 is the top bit alone: word 0 bit 29 set, word 3's alpha bits clear.
        assertEquals(1, (quad.word0() >>> 29) & 0x1);
        assertEquals(0, (quad.word3() >>> 25) & 0x7F);
        PackedAxisQuad low = PackedAxisQuad.of(
                3, 17, 9, 2, true,
                12, 5, 123456,
                40, 41, 15, 7, 200,
                10, 20, 30, PackedAxisQuad.FLAG_TINT_PRESENT, 0x7F);
        assertEquals(0x7F, low.alpha());
        assertEquals(0x7F, (low.word3() >>> 25) & 0x7F);
        assertEquals(0, (low.word0() >>> 29) & 0x1);
        // The pre-existing fields are undisturbed by the split alpha.
        assertEquals(3, quad.minX());
        assertEquals(17, quad.minY());
        assertEquals(9, quad.minZ());
        assertEquals(2, quad.axis());
        assertEquals(200, quad.shade());
        assertTrue(quad.hasTint());
        assertEquals(PackedAxisQuad.FLAG_TINT_PRESENT, quad.flags());
    }

    @Test
    void alphaRoundTripsForEveryValueAtMaximumCellCoordinates() {
        // The merge-up ruling's pin: the 12-bit cells and the baked alpha coexist at
        // full fidelity - every alpha value, at the maximum cell coordinates, with
        // word 0's reserved bits 30..31 staying clear and the record still 16 bytes.
        for (int alpha = 0; alpha <= 255; alpha++) {
            PackedAxisQuad quad = PackedAxisQuad.of(
                    63, 63, 63, 2, true,
                    16, 16, (1 << 20) - 1,
                    PackedAxisQuad.CELL_MASK, PackedAxisQuad.CELL_MASK, 15, 15, 255,
                    255, 255, 255, PackedAxisQuad.FLAG_TINT_PRESENT, alpha);
            assertEquals(alpha, quad.alpha(), "alpha " + alpha);
            assertEquals(PackedAxisQuad.CELL_MASK, quad.cellU(), "alpha " + alpha);
            assertEquals(PackedAxisQuad.CELL_MASK, quad.cellV(), "alpha " + alpha);
            assertEquals(0, (quad.word0() >>> 30) & 0x3, "alpha " + alpha);
            assertTrue(quad.hasTint(), "alpha " + alpha);
        }
        assertEquals(16L, PackedAxisQuad.BYTE_SIZE);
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
                GeneralQuad.fullSpriteUvPackedCopy(), 153, 128);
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
                new GeneralQuad(positions, 7, 3, 0, 0, GeneralQuad.fullSpriteUvPackedCopy(), 200)
                        .alpha());
        assertEquals(255, GeneralQuad.NO_ALPHA);
        assertThrows(IllegalArgumentException.class, () -> new GeneralQuad(
                positions, 7, 3, 0, 0, GeneralQuad.fullSpriteUvPackedCopy(), 200, -1));
        assertNotEquals(
                new GeneralQuad(positions, 7, 3, 0, 0, GeneralQuad.fullSpriteUvPackedCopy(), 200, 128),
                new GeneralQuad(positions, 7, 3, 0, 0, GeneralQuad.fullSpriteUvPackedCopy(), 200, 129));
    }
}
