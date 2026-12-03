package org.soutalab.facet.glcompat.gtnh.bytebuf;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.encodeASCIIUnsafe;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.encodeUTF8Unsafe;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memLengthASCII;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memLengthUTF8;

class MemoryUtilitiesContractTest {
    @Test
    void allocationAndReallocationPreserveBytes() {
        long address = MemoryUtilities.nmemAlloc(16);
        assertNotEquals(MemoryUtilities.NULL, address);
        try {
            MemoryUtilities.memPutLong(address, 0x1234_5678_9ABC_DEF0L);
            long resized = MemoryUtilities.nmemRealloc(address, 64);
            assertNotEquals(MemoryUtilities.NULL, resized);
            address = resized;
            assertEquals(0x1234_5678_9ABC_DEF0L, MemoryUtilities.memGetLong(address));
        } finally {
            MemoryUtilities.nmemFree(address);
        }

        long cleared = MemoryUtilities.nmemCalloc(4, 8);
        assertNotEquals(MemoryUtilities.NULL, cleared);
        try {
            for (int offset = 0; offset < 32; offset++) {
                assertEquals(0, MemoryUtilities.memGetByte(cleared + offset));
            }
        } finally {
            MemoryUtilities.nmemFree(cleared);
        }
    }

    @Test
    void rawAccessorsRoundTripAtAnUnalignedAddress() {
        long address = MemoryUtilities.nmemAlloc(16);
        assertNotEquals(MemoryUtilities.NULL, address);
        try {
            long slot = address + 1;
            MemoryUtilities.memPutByte(slot, (byte) 0);
            assertFalse(MemoryUtilities.memGetBoolean(slot));
            MemoryUtilities.memPutByte(slot, (byte) -1);
            assertEquals((byte) -1, MemoryUtilities.memGetByte(slot));
            assertTrue(MemoryUtilities.memGetBoolean(slot));
            MemoryUtilities.memPutShort(slot, (short) 0x8123);
            assertEquals((short) 0x8123, MemoryUtilities.memGetShort(slot));
            MemoryUtilities.memPutInt(slot, 0x89ABCDEF);
            assertEquals(0x89ABCDEF, MemoryUtilities.memGetInt(slot));
            MemoryUtilities.memPutLong(slot, 0x1234_5678_9ABC_DEF0L);
            assertEquals(0x1234_5678_9ABC_DEF0L, MemoryUtilities.memGetLong(slot));
            MemoryUtilities.memPutFloat(slot, -12.5f);
            assertEquals(-12.5f, MemoryUtilities.memGetFloat(slot));
            MemoryUtilities.memPutDouble(slot, 1.25);
            assertEquals(1.25, MemoryUtilities.memGetDouble(slot));
            MemoryUtilities.memPutCLong(slot, 0x1234_5678L);
            assertEquals(0x1234_5678L, MemoryUtilities.memGetCLong(slot));
            MemoryUtilities.memPutAddress(slot, address);
            assertEquals(address, MemoryUtilities.memGetAddress(slot));
        } finally {
            MemoryUtilities.nmemFree(address);
        }
    }

    @Test
    void bulkOperationsAndViewsShareNativeMemory() {
        long address = MemoryUtilities.nmemAlloc(64);
        assertNotEquals(MemoryUtilities.NULL, address);
        try {
            long destination = address + 32;
            MemoryUtilities.memSet(address, 0xA5, 32);
            MemoryUtilities.memSet(destination, 0, 32);
            MemoryUtilities.memCopy(address, destination, 32);

            ByteBuffer bytes = MemoryUtilities.memByteBuffer(destination, 32);
            assertTrue(bytes.isDirect());
            assertEquals(ByteOrder.nativeOrder(), bytes.order());
            assertEquals(destination, MemoryUtilities.memAddress0(bytes));
            for (int index = 0; index < bytes.capacity(); index++) {
                assertEquals((byte) 0xA5, bytes.get(index));
            }

            bytes.position(4).limit(24);
            ByteBuffer duplicate = MemoryUtilities.memDuplicate(bytes);
            assertEquals(destination, MemoryUtilities.memAddress0(duplicate));
            assertEquals(4, duplicate.position());
            assertEquals(24, duplicate.limit());
            assertEquals(destination + 4, MemoryUtilities.memAddress0(MemoryUtilities.memSlice(bytes)));
            assertEquals(destination + 8, MemoryUtilities.memAddress0(MemoryUtilities.memSlice(bytes, 4, 8)));

            IntBuffer ints = MemoryUtilities.memIntBuffer(destination, 8);
            ints.put(0, 0x12345678);
            assertEquals(0x12345678, bytes.getInt(0));
        } finally {
            MemoryUtilities.nmemFree(address);
        }
    }

    @Test
    void bytebufEncodersMatchLengthsAndWriteTerminators() {
        String ascii = "Facet";
        String utf8 = "Facet é 水 😀";
        long address = MemoryUtilities.nmemAlloc(64);
        assertNotEquals(MemoryUtilities.NULL, address);
        try {
            MemoryUtilities.memSet(address, 0xA5, 64);
            int asciiBytes = encodeASCIIUnsafe(ascii, true, address);
            assertEquals(memLengthASCII(ascii, true), asciiBytes);
            assertEquals(ascii.length() + 1, asciiBytes);
            for (int index = 0; index < ascii.length(); index++) {
                assertEquals((byte) ascii.charAt(index), MemoryUtilities.memGetByte(address + index));
            }
            assertEquals(0, MemoryUtilities.memGetByte(address + asciiBytes - 1));
            assertEquals((byte) 0xA5, MemoryUtilities.memGetByte(address + asciiBytes));

            MemoryUtilities.memSet(address, 0xA5, 64);
            int utf8Bytes = encodeUTF8Unsafe(utf8, true, address);
            assertEquals(memLengthUTF8(utf8, true), utf8Bytes);
            assertEquals(utf8.getBytes(StandardCharsets.UTF_8).length + 1, utf8Bytes);
            assertEquals(0, MemoryUtilities.memGetByte(address + utf8Bytes - 1));
            assertEquals((byte) 0xA5, MemoryUtilities.memGetByte(address + utf8Bytes));
            assertEquals(utf8, MultiReleaseTextDecoding.decodeUTF8(address, utf8Bytes - 1));
        } finally {
            MemoryUtilities.nmemFree(address);
        }
    }
}
