package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the push-block view elimination (issue #1822 next27):
 * {@code Lane1TerrainFrontend.writePushBlock} writes the 128-byte terrain
 * push block with absolute ByteBuffer puts instead of fresh FloatBuffer /
 * IntBuffer views per program bind. The bytes must be identical to the
 * previous view-based layout, in the buffer's own byte order.
 */
class PushBlock1822Next27ContractTest {

    private static final int PUSH_BYTES = 128;

    private static float[] viewProj() {
        float[] m = new float[16];
        for (int i = 0; i < 16; i++) {
            m[i] = 100.0f + i * 0.5f;
        }
        return m;
    }

    /** Reference: the pre-next27 view-based writer, kept here as the byte oracle. */
    private static void writeViaViews(ByteBuffer push, float[] viewProj, CameraSection section,
                                      int gridOriginX, int gridOriginY, int gridOriginZ,
                                      int lightCount, int textureCellCount) {
        FloatBuffer floats = push.asFloatBuffer();
        floats.put(viewProj, 0, 16);
        IntBuffer ints = push.asIntBuffer();
        ints.position(16);
        ints.put(section.x()).put(section.y()).put(section.z()).put(0);
        ints.put(gridOriginX >> 4).put(gridOriginY >> 4).put(gridOriginZ >> 4).put(0);
        ints.position(24);
        ints.put(lightCount);
        floats.position(25);
        floats.put(0.0f);
        ints.position(26);
        ints.put(textureCellCount).put(0);
        floats.position(28);
        floats.put(section.fracX()).put(section.fracY()).put(section.fracZ()).put(0.0f);
        push.position(0);
    }

    private static byte[] run(boolean viaViews, ByteOrder order) {
        ByteBuffer push = ByteBuffer.allocate(PUSH_BYTES).order(order);
        float[] vp = viewProj();
        CameraSection section = new CameraSection(-3, 64, 17, 0.25f, 0.5f, 0.75f);
        if (viaViews) {
            writeViaViews(push, vp, section, -32, 160, -161, 42, 7);
        } else {
            Lane1TerrainFrontend.writePushBlock(push, vp, section, -32, 160, -161, 42, 7);
        }
        byte[] out = new byte[PUSH_BYTES];
        push.position(0);
        push.get(out);
        return out;
    }

    @Test
    void bytesMatchViewBasedLayoutInNativeOrder() {
        assertArrayEquals(run(true, ByteOrder.nativeOrder()), run(false, ByteOrder.nativeOrder()));
    }

    @Test
    void bytesMatchViewBasedLayoutInLittleEndian() {
        assertArrayEquals(run(true, ByteOrder.LITTLE_ENDIAN), run(false, ByteOrder.LITTLE_ENDIAN));
    }

    @Test
    void fieldOffsetsAreExact() {
        ByteBuffer push = ByteBuffer.allocate(PUSH_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        float[] vp = viewProj();
        CameraSection section = new CameraSection(-3, 64, 17, 0.25f, 0.5f, 0.75f);
        Lane1TerrainFrontend.writePushBlock(push, vp, section, -32, 160, -161, 42, 7);
        for (int i = 0; i < 16; i++) {
            assertEquals(vp[i], push.getFloat(i * 4));
        }
        assertEquals(-3, push.getInt(64));
        assertEquals(64, push.getInt(68));
        assertEquals(17, push.getInt(72));
        assertEquals(0, push.getInt(76));
        // Grid origin rides as section coordinates: arithmetic shift, negatives included.
        assertEquals(-2, push.getInt(80));
        assertEquals(10, push.getInt(84));
        assertEquals(-11, push.getInt(88));
        assertEquals(0, push.getInt(92));
        assertEquals(42, push.getInt(96));
        assertEquals(0.0f, push.getFloat(100));
        assertEquals(7, push.getInt(104));
        assertEquals(0, push.getInt(108));
        assertEquals(0.25f, push.getFloat(112));
        assertEquals(0.5f, push.getFloat(116));
        assertEquals(0.75f, push.getFloat(120));
        assertEquals(0.0f, push.getFloat(124));
    }
}
