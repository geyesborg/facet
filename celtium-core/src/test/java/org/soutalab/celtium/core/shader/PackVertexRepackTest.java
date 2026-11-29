package org.soutalab.celtium.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The vertex repack's contract: a captured GL quad stream expands to the pack ABI's
 * triangle list with the converter's attribute vocabulary resolved by name, lightmap
 * normalised to [0,1], entity ids bit-exact in the integer seat, and layouts or modes
 * without a pack equivalent refused by name.
 */
class PackVertexRepackTest {

    private static final PackVertexRepack.Attribute VERTEX4 =
            new PackVertexRepack.Attribute("iris_Vertex", 4, PackVertexRepack.Scalar.FLOAT);
    private static final PackVertexRepack.Attribute COLOR4 =
            new PackVertexRepack.Attribute("iris_Color", 4, PackVertexRepack.Scalar.FLOAT);
    private static final PackVertexRepack.Attribute UV0 =
            new PackVertexRepack.Attribute("iris_MultiTexCoord0", 4, PackVertexRepack.Scalar.FLOAT);
    private static final PackVertexRepack.Attribute UV1 =
            new PackVertexRepack.Attribute("iris_MultiTexCoord1", 4, PackVertexRepack.Scalar.FLOAT);
    private static final PackVertexRepack.Attribute ENTITY_UINT =
            new PackVertexRepack.Attribute("mc_Entity", 1, PackVertexRepack.Scalar.UINT);
    private static final PackVertexRepack.DrawConstants NONE = PackVertexRepack.DrawConstants.NONE;

    /** One ITEM quad (format 4): pos3f, col4ub, tex2f, nrm3b + pad = 28 bytes. */
    private static byte[] itemQuad() {
        ByteBuffer buffer = ByteBuffer.allocate(28 * 4).order(ByteOrder.LITTLE_ENDIAN);
        float[][] pos = {{0f, 0f, 0f}, {1f, 0f, 0f}, {1f, 1f, 0f}, {0f, 1f, 0f}};
        float[][] uv = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};
        for (int i = 0; i < 4; i++) {
            buffer.putFloat(pos[i][0]).putFloat(pos[i][1]).putFloat(pos[i][2]);
            buffer.put((byte) 255).put((byte) 128).put((byte) 0).put((byte) 255);
            buffer.putFloat(uv[i][0]).putFloat(uv[i][1]);
            buffer.put((byte) 0).put((byte) 0).put((byte) 127).put((byte) 0);
        }
        return buffer.array();
    }

    private static ByteBuffer out(PackVertexRepack.Result result) {
        return ByteBuffer.wrap(result.vertices()).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void quadExpandsToSixVerticesWithPackAttributeOrder() {
        var result = PackVertexRepack.repackExpanded(itemQuad(), 4, 4, 7,
                List.of(VERTEX4, COLOR4, UV0), 0, NONE);
        assertNotNull(result);
        assertEquals(6, result.vertexCount());
        assertEquals((4 + 4 + 4) * 4, result.strideBytes());
        ByteBuffer out = out(result);
        // Triangle (0,1,2): the second vertex is source vertex 1 at (1,0,0).
        int second = result.strideBytes();
        assertEquals(1.0f, out.getFloat(second), 0.0f);
        assertEquals(0.0f, out.getFloat(second + 4), 0.0f);
        // Colour normalises: 128/255 in the green channel of vertex 0.
        assertEquals(128 / 255.0f, out.getFloat(16 + 4), 1.0e-6f);
        // UV of vertex 0 is (0,0).
        assertEquals(0.0f, out.getFloat(32), 0.0f);
    }

    @Test
    void entityIdIsBitExactInTheUintSeat() {
        var result = PackVertexRepack.repackExpanded(itemQuad(), 4, 4, 7,
                List.of(VERTEX4, ENTITY_UINT), 0x01020304, NONE);
        assertNotNull(result);
        ByteBuffer out = out(result);
        for (int v = 0; v < result.vertexCount(); v++) {
            assertEquals(0x01020304, out.getInt(v * result.strideBytes() + 16));
        }
    }

    @Test
    void lightmapShortsNormaliseToUnitRange() {
        // BLOCK format (3): pos3f, col4ub, tex2f, lm2s = 28 bytes; lightmap (240, 15).
        ByteBuffer buffer = ByteBuffer.allocate(28 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 4; i++) {
            buffer.putFloat(i).putFloat(0f).putFloat(0f);
            buffer.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255);
            buffer.putFloat(0f).putFloat(0f);
            buffer.putShort((short) 240).putShort((short) 15);
        }
        var result = PackVertexRepack.repackExpanded(buffer.array(), 3, 4, 7,
                List.of(VERTEX4, UV1), 0, NONE);
        assertNotNull(result);
        ByteBuffer out = out(result);
        assertEquals(240 / 65535.0f, out.getFloat(16), 1.0e-6f);
        assertEquals(15 / 65535.0f, out.getFloat(20), 1.0e-6f);
    }

    @Test
    void midTexCoordIsTheQuadCentroid() {
        var mid = new PackVertexRepack.Attribute("mc_midTexCoord", 2,
                PackVertexRepack.Scalar.FLOAT);
        var result = PackVertexRepack.repackExpanded(itemQuad(), 4, 4, 7,
                List.of(mid), 0, NONE);
        assertNotNull(result);
        ByteBuffer out = out(result);
        assertEquals(0.5f, out.getFloat(0), 0.0f);
        assertEquals(0.5f, out.getFloat(4), 0.0f);
    }

    @Test
    void lineAndPointModesHaveNoPackEquivalent() {
        assertEquals(-1, PackVertexRepack.topologyVertexCount(1, 4));
        assertEquals(-1, PackVertexRepack.topologyVertexCount(0, 4));
        assertNull(PackVertexRepack.repackExpanded(itemQuad(), 4, 4, 1,
                List.of(VERTEX4), 0, NONE));
    }

    @Test
    void triangleStripAlternatesWinding() {
        // 4 strip vertices -> 2 triangles -> 6 output vertices; the second triangle
        // swaps its first two vertices under the strip's alternating order: (2,1,3).
        ByteBuffer buffer = ByteBuffer.allocate(12 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 4; i++) {
            buffer.putFloat(i).putFloat(i * 10f).putFloat(0f);
        }
        var result = PackVertexRepack.repackExpanded(buffer.array(), 7, 4, 5,
                List.of(VERTEX4), 0, NONE);
        assertNotNull(result);
        assertEquals(6, result.vertexCount());
        ByteBuffer out = out(result);
        // Output vertices 3,4,5 are source vertices 2,1,3.
        assertEquals(2.0f, out.getFloat(3 * 16), 0.0f);
        assertEquals(1.0f, out.getFloat(4 * 16), 0.0f);
        assertEquals(10.0f, out.getFloat(4 * 16 + 4), 0.0f);
        assertEquals(3.0f, out.getFloat(5 * 16), 0.0f);
        assertTrue(result.filledMask() != 0L);
    }

    @Test
    void unknownAttributesAreCountedNotGuessed() {
        var alias = new PackVertexRepack.Attribute("vaPosition", 3,
                PackVertexRepack.Scalar.FLOAT);
        var result = PackVertexRepack.repackExpanded(itemQuad(), 4, 4, 7,
                List.of(alias, VERTEX4), 0, NONE);
        assertNotNull(result);
        assertEquals(0, result.unknownAttributes());
        // vaPosition is an alias of the position semantic, so both attributes fill.
        assertEquals(0b11L, result.filledMask());
        var weird = new PackVertexRepack.Attribute("custom_thing", 2,
                PackVertexRepack.Scalar.FLOAT);
        var result2 = PackVertexRepack.repackExpanded(itemQuad(), 4, 4, 7,
                List.of(weird), 0, NONE);
        assertNotNull(result2);
        assertEquals(1, result2.unknownAttributes());
        assertEquals(0L, result2.filledMask());
    }

    @Test
    void matrixMultiplyAndInverseRoundTrip() {
        float[] translate = new float[16];
        PackMatrixMath.identity(translate);
        translate[12] = 3f;
        translate[13] = -2f;
        translate[14] = 5f;
        float[] scale = new float[16];
        PackMatrixMath.identity(scale);
        scale[0] = 2f;
        scale[5] = 4f;
        scale[10] = 0.5f;
        float[] product = new float[16];
        PackMatrixMath.multiply(translate, scale, product);
        float[] inverse = new float[16];
        assertTrue(PackMatrixMath.invert(product, inverse));
        float[] roundTrip = new float[16];
        PackMatrixMath.multiply(product, inverse, roundTrip);
        float[] identity = new float[16];
        PackMatrixMath.identity(identity);
        for (int i = 0; i < 16; i++) {
            assertEquals(identity[i], roundTrip[i], 1.0e-5f);
        }
        // A singular matrix reports false and degrades to the identity.
        float[] singularOut = new float[16];
        assertFalse(PackMatrixMath.invert(new float[16], singularOut));
        assertEquals(1.0f, singularOut[0], 0.0f);
    }
}
