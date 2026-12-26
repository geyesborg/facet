package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * UUID hex is the identity contract the Vulkan device must match against the OpenGL context, so every byte value
 * must keep its exact two lowercase digits and only the buffer window may be read.
 */
class GlDeviceIdentityHexContractTest {
    @Test
    void everyByteValueKeepsItsTwoLowercaseDigits() {
        ByteBuffer buffer = ByteBuffer.allocate(256);
        StringBuilder expected = new StringBuilder(512);
        for (int value = 0; value < 256; value++) {
            buffer.put(value, (byte) value);
            expected.append(Character.forDigit(value >>> 4, 16));
            expected.append(Character.forDigit(value & 15, 16));
        }
        assertEquals(expected.toString(), GlDeviceIdentity.hex(buffer));
    }

    @Test
    void onlyTheBufferWindowIsReadAndItDoesNotMove() {
        ByteBuffer buffer = ByteBuffer.allocate(8);
        buffer.put(0, (byte) 0xde).put(1, (byte) 0xad);
        buffer.put(2, (byte) 0x00).put(3, (byte) 0xab).put(4, (byte) 0xff);
        buffer.put(5, (byte) 0xbe).put(6, (byte) 0xef).put(7, (byte) 0x42);
        buffer.position(2).limit(5);
        assertEquals("00abff", GlDeviceIdentity.hex(buffer));
        assertEquals(2, buffer.position());
        assertEquals(5, buffer.limit());
    }

    @Test
    void anEmptyWindowIsAnEmptyString() {
        ByteBuffer buffer = ByteBuffer.allocate(4);
        buffer.position(3).limit(3);
        assertEquals("", GlDeviceIdentity.hex(buffer));
        assertEquals("", GlDeviceIdentity.hex(ByteBuffer.allocate(0)));
    }
}
