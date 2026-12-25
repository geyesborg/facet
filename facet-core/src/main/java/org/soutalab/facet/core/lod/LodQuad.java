package org.soutalab.facet.core.lod;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * One textureless Lane 4 distant LOD quad in its packed 12-byte form (DESIGN-LANE4 §2.3, D-L4-3):
 * three 32-bit words pulled directly from the Lane 4 SSBO slab via vertex pulling MDI.
 * <p>
 * Bit layout:
 * <ul>
 *   <li>word0: {@code x(5b:0..31) | z(5b:0..31) | y(8b:0..255) | axis(2b:0=X,1=Y,2=Z) | negFace(1b)
 *       | extU(5b:0..31 -> 1..32) | extV(6b:0..63 -> 1..64)}</li>
 *   <li>word1: {@code colorR(8b) | colorG(8b) | colorB(8b) | alpha(6b:0..63) | isWater(1b) | isEmissive(1b)}</li>
 *   <li>word2: {@code skyLight(4b) | blockLight(4b) | ao4corners(8b: 4x2b) | materialClass(8b)
 *       | subChunkMaskBit(4b:0..15) | reserved(4b)}</li>
 * </ul>
 */
public record LodQuad(int word0, int word1, int word2) {

    public static final long BYTE_SIZE = 12L;

    public static final MemoryLayout LAYOUT = MemoryLayout.structLayout(
            ValueLayout.JAVA_INT.withName("word0"),
            ValueLayout.JAVA_INT.withName("word1"),
            ValueLayout.JAVA_INT.withName("word2"));

    public static final int AXIS_X = 0;
    public static final int AXIS_Y = 1;
    public static final int AXIS_Z = 2;

    public static final int MAX_ALPHA_6 = 63;

    public static final int MATERIAL_SOLID = 0;
    public static final int MATERIAL_GRASS = 1;
    public static final int MATERIAL_FOLIAGE = 2;
    public static final int MATERIAL_WATER = 3;
    public static final int MATERIAL_SNOW_ICE = 4;
    public static final int MATERIAL_SAND_STONE = 5;
    public static final int MATERIAL_EMISSIVE = 6;

    static {
        if (LAYOUT.byteSize() != BYTE_SIZE) {
            throw new ExceptionInInitializerError("LodQuad layout is " + LAYOUT.byteSize()
                    + " bytes, the contract says " + BYTE_SIZE);
        }
    }

    public LodQuad {
        // of() already refuses an axis outside X/Y/Z, but the raw-word
        // constructor and readFrom bypassed it: axis 3 has no face, and the
        // Lane 4 shader's else branch renders it as a Z face whose winding
        // mirror still tests axis == 2, so it draws mirrored with no signal.
        // The reserved top nibble of word2 is likewise named by no reader.
        // Refuse both here, where every construction path passes.
        if (((word0 >>> 18) & 0x3) == 0x3) {
            throw new IllegalArgumentException(
                    "word0 axis must be 0 (X), 1 (Y) or 2 (Z), got 3 in word0=" + word0);
        }
        if ((word2 >>> 28) != 0) {
            throw new IllegalArgumentException(
                    "word2 reserved bits 28..31 must be zero, got word2=" + word2);
        }
    }

    public static LodQuad of(
            int x, int z, int y, int axis, boolean negFace, int extU, int extV,
            int colorR, int colorG, int colorB, int alpha6, boolean isWater, boolean isEmissive,
            int skyLight, int blockLight, int ao4corners, int materialClass, int subChunkMaskBit) {
        int w0 = packWord0(x, z, y, axis, negFace, extU, extV);
        int w1 = packWord1(colorR, colorG, colorB, alpha6, isWater, isEmissive);
        int w2 = packWord2(skyLight, blockLight, ao4corners, materialClass, subChunkMaskBit);
        return new LodQuad(w0, w1, w2);
    }

    // The packers are the mesher's direct route to raw words, bypassing of().
    // They used to mask every field, so an out-of-field value silently aliased
    // a different quad (x=32 -> x=0, extU=0 -> extU=32, axis=3 -> the unnamed
    // axis the compact constructor refuses). Refuse by name here, where both
    // of() and the mesher pass; in-range packing is byte-identical.
    public static int packWord0(int x, int z, int y, int axis, boolean negFace, int extU, int extV) {
        requireRange("x", x, 0, 31);
        requireRange("z", z, 0, 31);
        requireRange("y", y, 0, 255);
        requireRange("axis", axis, 0, 2);
        requireRange("extU", extU, 1, 32);
        requireRange("extV", extV, 1, 64);
        return (x & 0x1F)
                | ((z & 0x1F) << 5)
                | ((y & 0xFF) << 10)
                | ((axis & 0x3) << 18)
                | ((negFace ? 1 : 0) << 20)
                | (((extU - 1) & 0x1F) << 21)
                | (((extV - 1) & 0x3F) << 26);
    }

    public static int packWord1(int colorR, int colorG, int colorB, int alpha6,
                                boolean isWater, boolean isEmissive) {
        requireRange("colorR", colorR, 0, 255);
        requireRange("colorG", colorG, 0, 255);
        requireRange("colorB", colorB, 0, 255);
        requireRange("alpha6", alpha6, 0, MAX_ALPHA_6);
        return (colorR & 0xFF)
                | ((colorG & 0xFF) << 8)
                | ((colorB & 0xFF) << 16)
                | ((alpha6 & 0x3F) << 24)
                | ((isWater ? 1 : 0) << 30)
                | ((isEmissive ? 1 : 0) << 31);
    }

    public static int packWord2(int skyLight, int blockLight, int ao4corners,
                                int materialClass, int subChunkMaskBit) {
        requireRange("skyLight", skyLight, 0, 15);
        requireRange("blockLight", blockLight, 0, 15);
        requireRange("ao4corners", ao4corners, 0, 255);
        requireRange("materialClass", materialClass, 0, 255);
        requireRange("subChunkMaskBit", subChunkMaskBit, 0, 15);
        return (skyLight & 0xF)
                | ((blockLight & 0xF) << 4)
                | ((ao4corners & 0xFF) << 8)
                | ((materialClass & 0xFF) << 16)
                | ((subChunkMaskBit & 0xF) << 24);
    }

    public static int packAo4(int c0, int c1, int c2, int c3) {
        requireRange("c0", c0, 0, 3);
        requireRange("c1", c1, 0, 3);
        requireRange("c2", c2, 0, 3);
        requireRange("c3", c3, 0, 3);
        return (c0 & 0x3) | ((c1 & 0x3) << 2) | ((c2 & 0x3) << 4) | ((c3 & 0x3) << 6);
    }

    public int x() {
        return word0 & 0x1F;
    }

    public int z() {
        return (word0 >>> 5) & 0x1F;
    }

    public int y() {
        return (word0 >>> 10) & 0xFF;
    }

    public int axis() {
        return (word0 >>> 18) & 0x3;
    }

    public boolean negFace() {
        return ((word0 >>> 20) & 0x1) != 0;
    }

    public int extU() {
        return ((word0 >>> 21) & 0x1F) + 1;
    }

    public int extV() {
        return ((word0 >>> 26) & 0x3F) + 1;
    }

    public int colorR() {
        return word1 & 0xFF;
    }

    public int colorG() {
        return (word1 >>> 8) & 0xFF;
    }

    public int colorB() {
        return (word1 >>> 16) & 0xFF;
    }

    public int alpha6() {
        return (word1 >>> 24) & 0x3F;
    }

    public boolean isWater() {
        return ((word1 >>> 30) & 0x1) != 0;
    }

    public boolean isEmissive() {
        return ((word1 >>> 31) & 0x1) != 0;
    }

    public int skyLight() {
        return word2 & 0xF;
    }

    public int blockLight() {
        return (word2 >>> 4) & 0xF;
    }

    public int ao4corners() {
        return (word2 >>> 8) & 0xFF;
    }

    public int aoCorner(int cornerIndex) {
        requireRange("cornerIndex", cornerIndex, 0, 3);
        return (word2 >>> (8 + cornerIndex * 2)) & 0x3;
    }

    public int materialClass() {
        return (word2 >>> 16) & 0xFF;
    }

    public int subChunkMaskBit() {
        return (word2 >>> 24) & 0xF;
    }

    public void writeTo(MemorySegment segment, long offset) {
        segment.set(ValueLayout.JAVA_INT, offset, word0);
        segment.set(ValueLayout.JAVA_INT, offset + 4L, word1);
        segment.set(ValueLayout.JAVA_INT, offset + 8L, word2);
    }

    public static LodQuad readFrom(MemorySegment segment, long offset) {
        return new LodQuad(
                segment.get(ValueLayout.JAVA_INT, offset),
                segment.get(ValueLayout.JAVA_INT, offset + 4L),
                segment.get(ValueLayout.JAVA_INT, offset + 8L));
    }

    private static void requireRange(String field, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(field + " = " + value + " is outside " + min + ".." + max);
        }
    }
}
