package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Bit-exact parity contract tests for wave-4 PackVertexRepack optimizations:
 * direct MemorySegment staging into fillAttributeFast, byte[] VarHandle output,
 * 256-entry color/normal LUTs, hoisted constant fills, and quad-stride MID_TEXCOORD.
 */
class PackVertexRepackWave4ParityTest {

    private static final List<PackVertexRepack.Attribute> FULL_IRIS_ATTRS = List.of(
            new PackVertexRepack.Attribute("iris_Vertex", 4, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("iris_Color", 4, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("iris_MultiTexCoord0", 4, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("iris_MultiTexCoord1", 4, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("iris_Normal", 3, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("mc_midTexCoord", 2, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("mc_Entity", 2, PackVertexRepack.Scalar.UINT),
            new PackVertexRepack.Attribute("at_entity", 4, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("at_tangent", 4, PackVertexRepack.Scalar.FLOAT),
            new PackVertexRepack.Attribute("custom_unknown_attr", 2, PackVertexRepack.Scalar.FLOAT)
    );

    @Test
    void memorySegmentOverloadsMatchArrayRepackBitForBitAcrossDrawModesAndFormats() {
        Random rng = new Random(0x5EED_4A1EL);
        int[] modes = {
                PackVertexRepack.GL_QUADS,
                PackVertexRepack.GL_TRIANGLES,
                PackVertexRepack.GL_TRIANGLE_STRIP,
                PackVertexRepack.GL_TRIANGLE_FAN
        };
        // Format 4 = ITEM (pos3f, col4ub, uv2f, nrm3b+pad, 28B)
        // Format 0 = POSITION only (pos3f, 12B) -> exercises constant fallback paths
        int[] formats = {4, 7, 3};
        PackVertexRepack.DrawConstants constants = new PackVertexRepack.DrawConstants(
                new float[]{0.25f, 0.5f, 0.75f, 0.9f},
                new float[]{0.125f, 0.875f},
                new float[]{240.0f, 192.0f});

        try (Arena arena = Arena.ofConfined()) {
            for (int formatId : formats) {
                GlVertexLayout.Layout layout = GlVertexLayout.layout(formatId);
                assertNotNull(layout);
                int vertexCount = 14; // non-multiple of 4 to test tail handling too
                byte[] sourceBytes = new byte[layout.strideBytes() * vertexCount];
                ByteBuffer bb = ByteBuffer.wrap(sourceBytes).order(ByteOrder.LITTLE_ENDIAN);
                for (int v = 0; v < vertexCount; v++) {
                    int base = v * layout.strideBytes();
                    bb.putFloat(base, (v % 4) + rng.nextFloat() * 0.25f);
                    bb.putFloat(base + 4, (v / 4) + rng.nextFloat() * 0.25f);
                    bb.putFloat(base + 8, rng.nextFloat() * 2.0f - 1.0f);
                    if (formatId == 4 || formatId == 3) {
                        sourceBytes[base + 12] = (byte) (v * 19);
                        sourceBytes[base + 13] = (byte) (v * 37 + 1);
                        sourceBytes[base + 14] = (byte) (255 - v * 13);
                        sourceBytes[base + 15] = (byte) 0x80;
                        bb.putFloat(base + 16, (v & 1) * 0.5f + 0.1f);
                        bb.putFloat(base + 20, ((v >> 1) & 1) * 0.5f + 0.2f);
                        sourceBytes[base + 24] = (byte) (-128 + v * 17);
                        sourceBytes[base + 25] = (byte) (127 - v * 11);
                        sourceBytes[base + 26] = (byte) (v * 7 - 50);
                        sourceBytes[base + 27] = 0;
                    }
                }
                MemorySegment nativeSrc = arena.allocate(sourceBytes.length);
                MemorySegment.copy(MemorySegment.ofArray(sourceBytes), 0L, nativeSrc, 0L, sourceBytes.length);

                for (int mode : modes) {
                    PackVertexRepack.Result expected = PackVertexRepack.repackExpanded(
                            sourceBytes, formatId, vertexCount, mode, FULL_IRIS_ATTRS, 10042, constants);
                    assertNotNull(expected);
                    int byteSize = expected.vertices().length;

                    byte[] arrTarget = new byte[byteSize + 16];
                    int v1 = PackVertexRepack.repackExpandedInto(
                            nativeSrc, formatId, vertexCount, mode, FULL_IRIS_ATTRS, 10042, -1, constants,
                            arrTarget, 8);
                    assertEquals(expected.vertexCount(), v1);
                    byte[] slice1 = new byte[byteSize];
                    System.arraycopy(arrTarget, 8, slice1, 0, byteSize);
                    assertArrayEquals(expected.vertices(), slice1,
                            "MemorySegment->byte[] mismatch for format=" + formatId + " mode=" + mode);

                    MemorySegment segTarget = arena.allocate(byteSize + 16);
                    int v2 = PackVertexRepack.repackExpandedInto(
                            nativeSrc, formatId, vertexCount, mode, FULL_IRIS_ATTRS, 10042, -1, constants,
                            segTarget, 8L);
                    assertEquals(expected.vertexCount(), v2);
                    byte[] slice2 = new byte[byteSize];
                    MemorySegment.copy(segTarget, 8L, MemorySegment.ofArray(slice2), 0L, byteSize);
                    assertArrayEquals(expected.vertices(), slice2,
                            "MemorySegment->MemorySegment mismatch for format=" + formatId + " mode=" + mode);

                    byte[] arrFromArr = new byte[byteSize + 16];
                    int v3 = PackVertexRepack.repackExpandedInto(
                            sourceBytes, formatId, vertexCount, mode, FULL_IRIS_ATTRS, 10042, -1, constants,
                            arrFromArr, 8);
                    assertEquals(expected.vertexCount(), v3);
                    byte[] slice3 = new byte[byteSize];
                    System.arraycopy(arrFromArr, 8, slice3, 0, byteSize);
                    assertArrayEquals(expected.vertices(), slice3,
                            "byte[]->byte[] mismatch for format=" + formatId + " mode=" + mode);
                }
            }
        }
    }

    @Test
    void all256UnsignedColorAndSignedNormalBytesMatchExactIeee754Bits() {
        // 256 vertices in ITEM format (format 4): 64 quads covering every single byte value 0..255.
        int vertexCount = 256;
        byte[] source = new byte[28 * vertexCount];
        ByteBuffer bb = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < vertexCount; i++) {
            int base = i * 28;
            bb.putFloat(base, i);
            bb.putFloat(base + 4, 0.0f);
            bb.putFloat(base + 8, 0.0f);
            source[base + 12] = (byte) i;
            source[base + 13] = (byte) (255 - i);
            source[base + 14] = (byte) ((i * 7) & 0xFF);
            source[base + 15] = (byte) ((i * 13) & 0xFF);
            bb.putFloat(base + 16, 0.0f);
            bb.putFloat(base + 20, 0.0f);
            source[base + 24] = (byte) i;
            source[base + 25] = (byte) (255 - i);
            source[base + 26] = (byte) (i - 128);
            source[base + 27] = 0;
        }
        List<PackVertexRepack.Attribute> attrs = List.of(
                new PackVertexRepack.Attribute("iris_Color", 4, PackVertexRepack.Scalar.FLOAT),
                new PackVertexRepack.Attribute("iris_Normal", 3, PackVertexRepack.Scalar.FLOAT));
        PackVertexRepack.Result res = PackVertexRepack.repackExpanded(
                source, 4, vertexCount, PackVertexRepack.GL_TRIANGLES, attrs, -1,
                PackVertexRepack.DrawConstants.NONE);
        assertNotNull(res);
        ByteBuffer out = ByteBuffer.wrap(res.vertices()).order(ByteOrder.LITTLE_ENDIAN);
        int tested = (vertexCount / 3) * 3;
        for (int i = 0; i < tested; i++) {
            int p = i * res.strideBytes();
            assertEquals(Float.floatToRawIntBits((i & 0xFF) / 255.0f),
                    Float.floatToRawIntBits(out.getFloat(p)));
            assertEquals(Float.floatToRawIntBits(((255 - i) & 0xFF) / 255.0f),
                    Float.floatToRawIntBits(out.getFloat(p + 4)));
            byte nb0 = (byte) i;
            byte nb1 = (byte) (255 - i);
            byte nb2 = (byte) (i - 128);
            assertEquals(Float.floatToRawIntBits(Math.max(-1.0f, Math.min(1.0f, nb0 / 127.0f))),
                    Float.floatToRawIntBits(out.getFloat(p + 16)));
            assertEquals(Float.floatToRawIntBits(Math.max(-1.0f, Math.min(1.0f, nb1 / 127.0f))),
                    Float.floatToRawIntBits(out.getFloat(p + 20)));
            assertEquals(Float.floatToRawIntBits(Math.max(-1.0f, Math.min(1.0f, nb2 / 127.0f))),
                    Float.floatToRawIntBits(out.getFloat(p + 24)));
        }
    }
}
