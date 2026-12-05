/*
 * Copyright LWJGL. All rights reserved. License terms: https://www.lwjgl.org/license
 */
package org.soutalab.facet.glcompat.gtnh.lwjgl2.memory;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;

import org.lwjgl.system.MemoryUtil;

/** Bridges Facet's LWJGL2 compatibility callers to the LWJGL 3 memory backend, including its FFM backend. */
public final class MemoryUtilities {
    public static final long NULL = MemoryUtil.NULL;
    public static final int PAGE_SIZE = MemoryUtil.PAGE_SIZE;
    public static final int CACHE_LINE_SIZE = MemoryUtil.CACHE_LINE_SIZE;

    private MemoryUtilities() {
    }

    public interface MemoryAllocator {
        long malloc(long size);

        long calloc(long count, long size);

        long realloc(long address, long size);

        void free(long address);
    }

    public static long nmemAlloc(long size) {
        return MemoryUtil.nmemAlloc(size);
    }

    public static long nmemCalloc(long count, long size) {
        return MemoryUtil.nmemCalloc(count, size);
    }

    public static long nmemRealloc(long address, long size) {
        return MemoryUtil.nmemRealloc(address, size);
    }

    public static void nmemFree(long address) {
        MemoryUtil.nmemFree(address);
    }

    public static long memAddress0(Buffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(ByteBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(ShortBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(CharBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(IntBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(LongBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(FloatBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static long memAddress0(DoubleBuffer buffer) {
        return MemoryUtil.memAddress0(buffer);
    }

    public static ByteBuffer memByteBuffer(long address, int capacity) {
        return MemoryUtil.memByteBuffer(address, capacity);
    }

    public static ShortBuffer memShortBuffer(long address, int capacity) {
        return MemoryUtil.memShortBuffer(address, capacity);
    }

    public static CharBuffer memCharBuffer(long address, int capacity) {
        return MemoryUtil.memCharBuffer(address, capacity);
    }

    public static IntBuffer memIntBuffer(long address, int capacity) {
        return MemoryUtil.memIntBuffer(address, capacity);
    }

    public static LongBuffer memLongBuffer(long address, int capacity) {
        return MemoryUtil.memLongBuffer(address, capacity);
    }

    public static FloatBuffer memFloatBuffer(long address, int capacity) {
        return MemoryUtil.memFloatBuffer(address, capacity);
    }

    public static DoubleBuffer memDoubleBuffer(long address, int capacity) {
        return MemoryUtil.memDoubleBuffer(address, capacity);
    }

    public static ByteBuffer memDuplicate(ByteBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static ShortBuffer memDuplicate(ShortBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static CharBuffer memDuplicate(CharBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static IntBuffer memDuplicate(IntBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static LongBuffer memDuplicate(LongBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static FloatBuffer memDuplicate(FloatBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static DoubleBuffer memDuplicate(DoubleBuffer buffer) {
        return MemoryUtil.memDuplicate(buffer);
    }

    public static ByteBuffer memSlice(ByteBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static ByteBuffer memSlice(ByteBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static ShortBuffer memSlice(ShortBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static ShortBuffer memSlice(ShortBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static CharBuffer memSlice(CharBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static CharBuffer memSlice(CharBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static IntBuffer memSlice(IntBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static IntBuffer memSlice(IntBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static LongBuffer memSlice(LongBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static LongBuffer memSlice(LongBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static FloatBuffer memSlice(FloatBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static FloatBuffer memSlice(FloatBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static DoubleBuffer memSlice(DoubleBuffer buffer) {
        return MemoryUtil.memSlice(buffer);
    }

    public static DoubleBuffer memSlice(DoubleBuffer buffer, int offset, int capacity) {
        return MemoryUtil.memSlice(buffer, offset, capacity);
    }

    public static boolean memGetBoolean(long address) {
        return MemoryUtil.memGetBoolean(address);
    }

    public static byte memGetByte(long address) {
        return MemoryUtil.memGetByte(address);
    }

    public static void memPutByte(long address, byte value) {
        MemoryUtil.memPutByte(address, value);
    }

    public static short memGetShort(long address) {
        return MemoryUtil.memGetShortUnaligned(address);
    }

    public static void memPutShort(long address, short value) {
        MemoryUtil.memPutShortUnaligned(address, value);
    }

    public static int memGetInt(long address) {
        return MemoryUtil.memGetIntUnaligned(address);
    }

    public static void memPutInt(long address, int value) {
        MemoryUtil.memPutIntUnaligned(address, value);
    }

    public static long memGetLong(long address) {
        return MemoryUtil.memGetLongUnaligned(address);
    }

    public static void memPutLong(long address, long value) {
        MemoryUtil.memPutLongUnaligned(address, value);
    }

    public static float memGetFloat(long address) {
        return MemoryUtil.memGetFloatUnaligned(address);
    }

    public static void memPutFloat(long address, float value) {
        MemoryUtil.memPutFloatUnaligned(address, value);
    }

    public static double memGetDouble(long address) {
        return MemoryUtil.memGetDoubleUnaligned(address);
    }

    public static void memPutDouble(long address, double value) {
        MemoryUtil.memPutDoubleUnaligned(address, value);
    }

    public static long memGetCLong(long address) {
        return MemoryUtil.memGetCLongUnaligned(address);
    }

    public static void memPutCLong(long address, long value) {
        MemoryUtil.memPutCLongUnaligned(address, value);
    }

    public static long memGetAddress(long address) {
        return MemoryUtil.memGetAddressUnaligned(address);
    }

    public static void memPutAddress(long address, long value) {
        MemoryUtil.memPutAddressUnaligned(address, value);
    }

    public static void memCopy(long source, long destination, long bytes) {
        MemoryUtil.memCopy(source, destination, bytes);
    }

    public static void memSet(long address, int value, long bytes) {
        MemoryUtil.memSet(address, value, bytes);
    }

    public static String memUTF8(long address, int length) {
        return MemoryUtil.memUTF8(address, length);
    }
}
