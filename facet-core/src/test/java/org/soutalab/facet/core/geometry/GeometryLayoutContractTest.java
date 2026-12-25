package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import org.junit.jupiter.api.Test;

/**
 * The geometry contracts are byte sizes and bit layouts (design section 2.1): 16 B / 84 B / 64 B
 * (the descriptor grew from 48 B when the Q8 ruling gave it a dedicated midTexCoordBase, and
 * its record size is the 64 B std430 stride of the GLSL twin - 52 B of fields plus the
 * alignment tail - not the packed field size).
 * These tests pin them, because every later stage generates and consumes exactly these bits.
 * The general quad's 84 B form is the 64 B base + 16 B of per-corner Q1.15 sprite-local UV
 * (Neon UV ruling NEON-UV-RULING-2026-11-28) + the 4 B baked shade word
 * (GRASS-SHADE-ORIGIN-CHECK-2026-11-29 section 6).
 */
class GeometryLayoutContractTest {

    @Test
    void layoutSizesMatchTheContract() {
        assertEquals(16L, PackedAxisQuad.BYTE_SIZE);
        assertEquals(16L, PackedAxisQuad.LAYOUT.byteSize());
        assertEquals(84L, GeneralQuad.BYTE_SIZE);
        assertEquals(84L, GeneralQuad.LAYOUT.byteSize());
        assertEquals(0L, GeneralQuad.BYTE_SIZE % 4L);
        assertEquals(64L, GeneralQuad.UV_PACKED_OFFSET);
        assertEquals(80L, GeneralQuad.SHADE_OFFSET);
        assertEquals(64L, SectionDesc.BYTE_SIZE);
        assertEquals(64L, SectionDesc.LAYOUT.byteSize());
    }

    @Test
    void packedAxisQuadFieldsRoundTrip() {
        PackedAxisQuad quad = PackedAxisQuad.of(
                3, 17, 9, 2, true,
                12, 5, 123456,
                0xFAB, 0xBCD, 15, 7, 200,
                10, 20, 30, PackedAxisQuad.FLAG_TINT_PRESENT);
        assertEquals(3, quad.minX());
        assertEquals(17, quad.minY());
        assertEquals(9, quad.minZ());
        assertEquals(2, quad.axis());
        assertTrue(quad.negativeFacing());
        assertEquals(12, quad.extentU());
        assertEquals(5, quad.extentV());
        assertEquals(123456, quad.textureIndex());
        assertEquals(0xFAB, quad.cellU());
        assertEquals(0xF, (quad.word0() >>> 21) & 15);
        assertEquals(0xAB, quad.word2() & 255);
        assertEquals(0xBCD, quad.cellV());
        assertEquals(0xB, (quad.word0() >>> 25) & 15);
        assertEquals(0xCD, (quad.word2() >>> 8) & 255);
        assertEquals(15, quad.skyLight());
        assertEquals(7, quad.blockLight());
        assertEquals(200, quad.shade());
        assertEquals(10, quad.tintR());
        assertEquals(20, quad.tintG());
        assertEquals(30, quad.tintB());
        assertTrue(quad.hasTint());
    }

    @Test
    void packedAxisQuadRejectsOutOfRangeFields() {
        assertThrows(IllegalArgumentException.class, () -> PackedAxisQuad.of(
                64, 0, 0, 0, false, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> PackedAxisQuad.of(
                0, 0, 0, 0, false, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> PackedAxisQuad.of(
                0, 0, 0, 3, false, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> PackedAxisQuad.of(
                0, 0, 0, 0, false, 1, 1, 1 << 20, 0, 0, 0, 0, 0, 0, 0, 0, 0));
    }

    @Test
    void packedAxisQuadSegmentRoundTrip() {
        PackedAxisQuad quad = PackedAxisQuad.of(
                1, 2, 3, 1, false, 16, 16, 7, 0, 0, 3, 4, 255, 0, 0, 0, 0);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(PackedAxisQuad.BYTE_SIZE * 2L);
            quad.writeTo(segment, PackedAxisQuad.BYTE_SIZE);
            assertEquals(quad, PackedAxisQuad.readFrom(segment, PackedAxisQuad.BYTE_SIZE));
        }
    }

    @Test
    void generalQuadSegmentRoundTrip() {
        float[] positions = {0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f};
        GeneralQuad quad = new GeneralQuad(positions, 42, 0x1234, GeneralQuad.packNormal(0f, 1f, 0f), 9);
        positions[0] = 99f;
        assertEquals(0f, quad.cornerX(0), 0.0f);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(GeneralQuad.BYTE_SIZE);
            quad.writeTo(segment, 0L);
            assertEquals(quad, GeneralQuad.readFrom(segment, 0L));
        }
    }

    @Test
    void generalQuadShadeWordRoundTrips() {
        float[] positions = {0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f};
        GeneralQuad quad = new GeneralQuad(positions, 7, 3, 0, 0,
                GeneralQuad.fullSpriteUvPackedCopy(), 153);
        assertEquals(153, quad.shade());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(GeneralQuad.BYTE_SIZE);
            quad.writeTo(segment, 0L);
            // The shade word lands at offset 80 (word 20) and nowhere else. Since
            // WATER-02 the word packs the baked alpha in its second byte; this quad
            // predates the alpha field, so its alpha is the opaque default.
            assertEquals(153 | (GeneralQuad.NO_ALPHA << 8),
                    segment.get(java.lang.foreign.ValueLayout.JAVA_INT,
                            GeneralQuad.SHADE_OFFSET));
            assertEquals(quad, GeneralQuad.readFrom(segment, 0L));
        }
        // The constructors that predate the shade word default to no shade.
        assertEquals(GeneralQuad.NO_SHADE,
                new GeneralQuad(positions, 7, 3, 0, 0).shade());
        assertEquals(255, GeneralQuad.NO_SHADE);
        assertThrows(IllegalArgumentException.class, () -> new GeneralQuad(
                positions, 7, 3, 0, 0, GeneralQuad.fullSpriteUvPackedCopy(), 256));
    }

    @Test
    void generalQuadUvSegmentRoundTrip() {
        float[] positions = {0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f};
        int[] uvs = {GeneralQuad.packUv(0.25f, 0.5f), GeneralQuad.packUv(0.25f, 0.75f),
                GeneralQuad.packUv(0.5f, 0.75f), GeneralQuad.packUv(0.5f, 0.5f)};
        GeneralQuad quad = new GeneralQuad(positions, 7, 3, 0, 0, uvs);
        uvs[0] = 0;
        assertEquals(GeneralQuad.packUv(0.25f, 0.5f), quad.uvPacked(0));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(GeneralQuad.BYTE_SIZE);
            quad.writeTo(segment, 0L);
            assertEquals(quad, GeneralQuad.readFrom(segment, 0L));
            // The UV words land at offsets 64..79 and nowhere else.
            assertEquals(quad.uvPacked(3), segment.get(java.lang.foreign.ValueLayout.JAVA_INT, 76L));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new GeneralQuad(new float[12], 0, 0, 0, 0, new int[3]));
    }

    /** Ruling section 5.1: dyadic boundaries round-trip through Q1.15 with zero error. */
    @Test
    void generalQuadUvBoundariesAreBitExact() {
        float[] exact = {0.0f, 1.0f, 0.5f, 0.25f, 0.75f};
        for (float v : exact) {
            assertUvRoundTrip(v, v, 0.0f);
        }
        for (int k = 0; k <= 16; k++) {
            assertUvRoundTrip(k / 16.0f, k / 16.0f, 0.0f);
        }
        for (int k = 0; k <= 64; k++) {
            assertUvRoundTrip(k / 64.0f, k / 64.0f, 0.0f);
        }
    }

    /** Ruling section 5.1: rotated / flipped / partial-rectangle corner UVs round-trip per corner. */
    @Test
    void generalQuadUvArbitraryCornersRoundTrip() {
        float[][] corners = {
                {0.1f, 0.9f},   // flipped V
                {0.333f, 0.125f}, // partial rectangle corner
                {0.9f, 0.1f},   // 90-degree rotated partner
                {0.6180339f, 0.382f}}; // non-dyadic diagonal
        int[] packed = new int[4];
        for (int c = 0; c < 4; c++) {
            packed[c] = GeneralQuad.packUv(corners[c][0], corners[c][1]);
        }
        float tolerance = 1.0f / 65536.0f;
        for (int c = 0; c < 4; c++) {
            assertEquals(corners[c][0], GeneralQuad.unpackUvU(packed[c]), tolerance);
            assertEquals(corners[c][1], GeneralQuad.unpackUvV(packed[c]), tolerance);
        }
    }

    /** Ruling section 5.1: out-of-range and non-finite inputs clamp without cross-half leakage. */
    @Test
    void generalQuadUvClampingIsSafe() {
        assertEquals(0.0f, GeneralQuad.unpackUvU(GeneralQuad.packUv(-1e-5f, -1e-5f)), 0.0f);
        assertEquals(1.0f, GeneralQuad.unpackUvU(GeneralQuad.packUv(1.00001f, 0.0f)), 0.0f);
        assertEquals(0.0f, GeneralQuad.unpackUvU(GeneralQuad.packUv(Float.NaN, 0.0f)), 0.0f);
        assertEquals(0.0f, GeneralQuad.unpackUvV(GeneralQuad.packUv(0.0f, Float.POSITIVE_INFINITY)), 0.0f);
        assertEquals(0.0f, GeneralQuad.unpackUvU(GeneralQuad.packUv(Float.NEGATIVE_INFINITY, 0.0f)), 0.0f);
        // 32768 is 0x8000: the halves must not sign-extend into each other.
        int both = GeneralQuad.packUv(1.0f, 1.0f);
        assertEquals(0x8000, both & 0xFFFF);
        assertEquals(0x8000, (both >>> 16) & 0xFFFF);
        assertEquals(1.0f, GeneralQuad.unpackUvU(both), 0.0f);
        assertEquals(1.0f, GeneralQuad.unpackUvV(both), 0.0f);
        int vOnly = GeneralQuad.packUv(0.0f, 1.0f);
        assertEquals(0, vOnly & 0xFFFF);
        assertEquals(0.0f, GeneralQuad.unpackUvU(vOnly), 0.0f);
    }

    private static void assertUvRoundTrip(float u, float v, float tolerance) {
        int packed = GeneralQuad.packUv(u, v);
        assertEquals(u, GeneralQuad.unpackUvU(packed), tolerance);
        assertEquals(v, GeneralQuad.unpackUvV(packed), tolerance);
    }

    @Test
    void generalQuadNormalPackingRoundTrips() {
        int packed = GeneralQuad.packNormal(0.0f, 1.0f, 0.0f);
        assertEquals(0.0f, GeneralQuad.unpackNormalComponent(packed, 0), 0.002f);
        assertEquals(1.0f, GeneralQuad.unpackNormalComponent(packed, 10), 0.002f);
        assertEquals(0.0f, GeneralQuad.unpackNormalComponent(packed, 20), 0.002f);
        int diagonal = GeneralQuad.packNormal(0.0f, 0.70710678f, -0.70710678f);
        assertEquals(0.70710678f, GeneralQuad.unpackNormalComponent(diagonal, 10), 0.002f);
        assertEquals(-0.70710678f, GeneralQuad.unpackNormalComponent(diagonal, 20), 0.002f);
        assertThrows(IllegalArgumentException.class,
                () -> new GeneralQuad(new float[11], 0, 0, 0, 0));
    }

    @Test
    void generalQuadNormalPackingToleratesUnnormalisedBakedNormals() {
        // Neeyo crash (mclo.gs/reAU6Dv): a baked quad whose byte normal carries the -128
        // code decodes to -128/127 = -1.007874 and used to throw out of the terrain build.
        int packed = GeneralQuad.packNormal(-1.007874f, 0.0f, 0.0f);
        assertEquals(-1.0f, GeneralQuad.unpackNormalComponent(packed, 0), 0.002f);
        assertEquals(0.0f, GeneralQuad.unpackNormalComponent(packed, 10), 0.002f);
        // An unnormalised input keeps its direction; only its length is discarded.
        int scaled = GeneralQuad.packNormal(0.0f, 2.0f, 0.0f);
        assertEquals(1.0f, GeneralQuad.unpackNormalComponent(scaled, 10), 0.002f);
        int diagonal = GeneralQuad.packNormal(3.0f, 0.0f, 4.0f);
        assertEquals(0.6f, GeneralQuad.unpackNormalComponent(diagonal, 0), 0.002f);
        assertEquals(0.8f, GeneralQuad.unpackNormalComponent(diagonal, 20), 0.002f);
        // Zero-length and non-finite inputs have no direction: canonical up, never a throw.
        int zero = GeneralQuad.packNormal(0.0f, 0.0f, 0.0f);
        assertEquals(1.0f, GeneralQuad.unpackNormalComponent(zero, 10), 0.002f);
        int nan = GeneralQuad.packNormal(Float.NaN, 0.0f, 0.0f);
        assertEquals(1.0f, GeneralQuad.unpackNormalComponent(nan, 10), 0.002f);
    }

    @Test
    void sectionDescSegmentRoundTripAndAuxiliaryRule() {
        SectionDesc desc = new SectionDesc(10, 4, -7, 3, 4096L, 8192L, 120, 5, 64,
                SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD);
        assertFalse(desc.hasAuxiliaryColumn());
        assertFalse(desc.hasMidTexCoordColumn());
        assertEquals(125, desc.totalQuadCount());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(SectionDesc.BYTE_SIZE);
            desc.writeTo(segment, 0L);
            assertEquals(desc, SectionDesc.readFrom(segment, 0L));
        }
        SectionDesc withAux = new SectionDesc(0, 0, 0, 0, 0L, 0L, 8, 0, 0, 2048,
                SectionDesc.NO_MID_TEXCOORD);
        assertTrue(withAux.hasAuxiliaryColumn());
        assertFalse(withAux.hasMidTexCoordColumn());
        SectionDesc withMid = new SectionDesc(0, 0, 0, 0, 0L, 0L, 8, 0, 0,
                SectionDesc.NO_AUXILIARY, 512);
        assertFalse(withMid.hasAuxiliaryColumn());
        assertTrue(withMid.hasMidTexCoordColumn());
        assertThrows(IllegalArgumentException.class,
                () -> new SectionDesc(0, 0, 0, 0, -1L, 0L, 0, 0, 0, SectionDesc.NO_AUXILIARY,
                        SectionDesc.NO_MID_TEXCOORD));
    }
}
