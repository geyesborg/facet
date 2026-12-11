/*
 * Copyright LWJGL. All rights reserved. License terms: https://www.lwjgl.org/license
 */
package org.soutalab.facet.glcompat.gtnh.bytebuf;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */

import static org.soutalab.facet.glcompat.gtnh.bytebuf.APIUtil.apiCheckAllocation;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.APIUtil.apiGetBytes;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Checks.CHECKS;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Checks.DEBUG;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Checks.check;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.LazyInit.ALLOCATOR;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.LazyInit.ALLOCATOR_IMPL;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Pointer.BITS32;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Pointer.BITS64;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Pointer.CLONG_SIZE;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.Pointer.POINTER_SHIFT;
import static java.lang.Character.isHighSurrogate;
import static java.lang.Character.toCodePoint;
import static java.lang.Math.min;

import java.nio.Buffer;
import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.PointerBuffer;

/**
 * Native-memory facade for the converted GLSM front.
 *
 * <p>Allocation, addressing, slicing and view creation forward to
 * LWJGL 3 {@link org.lwjgl.system.MemoryUtil}; the generated section at
 * the end of this class holds those one-line forwards, re-emitted from
 * the interface spec. Text codecs (ASCII/UTF-8/UTF-16) and the allocator
 * accessors are implemented in the body above it because LWJGL does not
 * expose equivalents publicly. Codec methods do not validate codepoints;
 * malformed input needs the JDK charset codecs instead.</p>
 */
public final class MemoryUtilities {

    public static boolean mathIsPoT(int value) {
        return Integer.bitCount(value) == 1;
    }

    public static int mathRoundPoT(int value) {
        return 1 << (32 - Integer.numberOfLeadingZeros(value - 1));
    }

    public static boolean mathHasZeroByte(int value) {
        return ((value - 0x01010101) & ~value & 0x80808080) != 0;
    }

    public static boolean mathHasZeroByte(long value) {
        return ((value - 0x0101010101010101L) & ~value & 0x8080808080808080L) != 0L;
    }

    public static boolean mathHasZeroShort(int value) {
        return ((value - 0x00010001) & ~value & 0x80008000) != 0;
    }

    public static boolean mathHasZeroShort(long value) {
        return ((value - 0x0001000100010001L) & ~value & 0x8000800080008000L) != 0L;
    }

    public static final long NULL = 0L;

    public static final int PAGE_SIZE;

    public static final int CACHE_LINE_SIZE;

    static final int ARRAY_TLC_SIZE = 8192;

    static final ThreadLocal<byte[]> ARRAY_TLC_BYTE = ThreadLocal.withInitial(() -> new byte[ARRAY_TLC_SIZE]);
    static final ThreadLocal<char[]> ARRAY_TLC_CHAR = ThreadLocal.withInitial(() -> new char[ARRAY_TLC_SIZE]);

    static final ByteOrder NATIVE_ORDER = ByteOrder.nativeOrder();

    private static final Charset UTF16 = NATIVE_ORDER == ByteOrder.LITTLE_ENDIAN ? StandardCharsets.UTF_16LE
            : StandardCharsets.UTF_16BE;

    static {
        PAGE_SIZE = org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.PAGE_SIZE;
        CACHE_LINE_SIZE = org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.CACHE_LINE_SIZE;
    }

    static final class LazyInit {

        private LazyInit() {}

        static final MemoryAllocator ALLOCATOR_IMPL;
        static final MemoryAllocator ALLOCATOR;

        static {
            boolean debug = Boolean.getBoolean("org.lwjgl.util.DebugAllocator");

            ALLOCATOR_IMPL = MemoryManage.getInstance();
            ALLOCATOR = ALLOCATOR_IMPL;
        }
    }

    private MemoryUtilities() {}

    public interface MemoryAllocator {

        long malloc(long size);

        long calloc(long num, long size);

        long realloc(long ptr, long size);

        void free(long ptr);
    }

    public static MemoryAllocator getAllocator() {
        return getAllocator(false);
    }

    public static MemoryAllocator getAllocator(boolean tracked) {
        return tracked ? ALLOCATOR : ALLOCATOR_IMPL;
    }

    private static long getAllocationSize(int elements, int elementShift) {
        return apiCheckAllocation(
                elements,
                Integer.toUnsignedLong(elements) << elementShift,
                BITS64 ? Long.MAX_VALUE : 0xFFFF_FFFFL);
    }

    private static <T extends Buffer> T realloc(@Nullable T old_p, T new_p, int size) {
        if (old_p != null) {
            new_p.position(min(old_p.position(), size));
        }
        return new_p;
    }

    private static long address(int position, int elementShift, long address) {
        return address + ((position & 0xFFFF_FFFFL) << elementShift);
    }

    public static long memAddress(PointerBuffer buffer) {
        return address(buffer.position(), POINTER_SHIFT, buffer.address());
    }

    public static long memAddress(PointerBuffer buffer, int position) {
        Objects.requireNonNull(buffer);
        return address(position, POINTER_SHIFT, buffer.address());
    }

    public static long memAddressSafe(@Nullable Pointer pointer) {
        return pointer == null ? NULL : pointer.address();
    }

    public static @Nullable ByteBuffer memByteBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferByte(address, capacity);
    }

    public static @Nullable ShortBuffer memShortBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferShort(address, capacity);
    }

    public static @Nullable CharBuffer memCharBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferChar(address, capacity);
    }

    public static @Nullable IntBuffer memIntBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferInt(address, capacity);
    }

    public static @Nullable LongBuffer memLongBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferLong(address, capacity);
    }

    public static @Nullable FloatBuffer memFloatBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferFloat(address, capacity);
    }

    public static @Nullable DoubleBuffer memDoubleBufferSafe(long address, int capacity) {
        return address == NULL ? null : wrapBufferDouble(address, capacity);
    }

    public static @Nullable PointerBuffer memPointerBufferSafe(long address, int capacity) {
        return address == NULL ? null : PointerBuffer.create(memByteBuffer(address, capacity));
    }

    private static void checkSliceRange(Buffer buffer, int offset, int capacity) {
        int position = buffer.position() + offset;
        if (offset < 0 || buffer.limit() < position) {
            throw new IllegalArgumentException();
        }
        if (capacity < 0 || buffer.capacity() - position < capacity) {
            throw new IllegalArgumentException();
        }
    }

    private static int write8(long target, int offset, int value) {
        org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memPutByte(target + Integer.toUnsignedLong(offset), (byte) value);
        return offset + 1;
    }

    private static int write8Safe(long target, int offset, int maxLength, int value) {
        if (offset == maxLength) {
            throw new BufferOverflowException();
        }
        org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memPutByte(target + Integer.toUnsignedLong(offset), (byte) value);
        return offset + 1;
    }

    private static int write16(long target, int offset, char value) {
        org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memPutShort(target + Integer.toUnsignedLong(offset), (short) value);
        return offset + 2;
    }

    public static @Nullable ByteBuffer memASCIISafe(@Nullable CharSequence text) {
        return text == null ? null : memASCII(text, true);
    }

    public static @Nullable ByteBuffer memASCIISafe(@Nullable CharSequence text, boolean nullTerminated) {
        return text == null ? null : memASCII(text, nullTerminated);
    }

    static int encodeASCIIUnsafe(CharSequence text, boolean nullTerminated, long target) {
        int i = 0, len = text.length();

        while (i < len) {
            i = write8(target, i, text.charAt(i));
        }

        if (nullTerminated) {
            i = write8(target, i, 0);
        }

        return i;
    }

    public static @Nullable ByteBuffer memUTF8Safe(@Nullable CharSequence text) {
        return text == null ? null : memUTF8(text, true);
    }

    public static @Nullable ByteBuffer memUTF8Safe(@Nullable CharSequence text, boolean nullTerminated) {
        return text == null ? null : memUTF8(text, nullTerminated);
    }

    static int encodeUTF8Unsafe(CharSequence text, boolean nullTerminated, long target) {
        int p = 0, i = 0, len = text.length();

        while (i < len) {
            char c = text.charAt(i++);
            if (c < 0x80) {
                p = write8(target, p, c);
            } else {
                int cp = c;
                if (c < 0x800) {
                    p = write8(target, p, 0xC0 | cp >> 6);
                } else {
                    if (!isHighSurrogate(c)) {
                        p = write8(target, p, 0xE0 | cp >> 12);
                    } else {
                        cp = toCodePoint(c, text.charAt(i++));

                        p = write8(target, p, 0xF0 | cp >> 18);
                        p = write8(target, p, 0x80 | cp >> 12 & 0x3F);
                    }
                    p = write8(target, p, 0x80 | cp >> 6 & 0x3F);
                }
                p = write8(target, p, 0x80 | cp & 0x3F);
            }
        }

        if (nullTerminated) {
            p = write8(target, p, 0);
        }

        return p;
    }

    static int encodeUTF8Safe(CharSequence text, boolean nullTerminated, long target, int maxLength) {
        int p = 0, i = 0, length = text.length();

        // ASCII fast path
        while (i < length) {
            char c = text.charAt(i);
            if (0x80 <= c) {
                break;
            }
            p = write8(target, p, c); // have already checked that text.length() <= maxLength
            i++;
        }

        // Slow path
        while (i < length) {
            char c = text.charAt(i++);
            if (c < 0x80) {
                p = write8Safe(target, p, maxLength, c);
            } else {
                int cp = c;
                if (c < 0x800) {
                    p = write8Safe(target, p, maxLength, 0xC0 | cp >> 6);
                } else {
                    if (!isHighSurrogate(c)) {
                        p = write8Safe(target, p, maxLength, 0xE0 | cp >> 12);
                    } else {
                        cp = toCodePoint(c, text.charAt(i++));

                        p = write8Safe(target, p, maxLength, 0xF0 | cp >> 18);
                        p = write8Safe(target, p, maxLength, 0x80 | cp >> 12 & 0x3F);
                    }
                    p = write8Safe(target, p, maxLength, 0x80 | cp >> 6 & 0x3F);
                }
                p = write8Safe(target, p, maxLength, 0x80 | cp & 0x3F);
            }
        }

        if (nullTerminated) {
            p = write8Safe(target, p, maxLength, 0);
        }

        return p;
    }

    public static @Nullable ByteBuffer memUTF16Safe(@Nullable CharSequence text) {
        return text == null ? null : memUTF16(text, true);
    }

    public static @Nullable ByteBuffer memUTF16Safe(@Nullable CharSequence text, boolean nullTerminated) {
        return text == null ? null : memUTF16(text, nullTerminated);
    }

    static int encodeUTF16Unsafe(CharSequence text, boolean nullTerminated, long target) {
        int p = 0, i = 0, len = text.length();

        while (i < len) {
            p = write16(target, p, text.charAt(i++));
        }

        if (nullTerminated) {
            p = write16(target, p, '\0');
        }

        return p;
    }

    private static int memLengthNT1(long address, int maxLength) {
        if (CHECKS) {
            check(address);
        }
        return BITS64 ? strlen64NT1(address, maxLength) : strlen32NT1(address, maxLength);
    }

    private static int strlen64NT1(long address, int maxLength) {
        int i = 0;

        if (8 <= maxLength) {
            int misalignment = (int) address & 7;
            if (misalignment != 0) {
                // Align to 8 bytes
                for (int len = 8 - misalignment; i < len; i++) {
                    if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetByte(address + i) == 0) {
                        return i;
                    }
                }
            }

            // Aligned longs for performance
            for (; i <= maxLength - 8; i += 8) {
                if (mathHasZeroByte(org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetLong(address + i))) {
                    break;
                }
            }
        }

        // Tail
        for (; i < maxLength; i++) {
            if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetByte(address + i) == 0) {
                break;
            }
        }

        return i;
    }

    private static int strlen32NT1(long address, int maxLength) {
        int i = 0;

        if (4 <= maxLength) {
            int misalignment = (int) address & 3;
            if (misalignment != 0) {
                // Align to 4 bytes
                for (int len = 4 - misalignment; i < len; i++) {
                    if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetByte(address + i) == 0) {
                        return i;
                    }
                }
            }

            // Aligned ints for performance
            for (; i <= maxLength - 4; i += 4) {
                if (mathHasZeroByte(org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetInt(address + i))) {
                    break;
                }
            }
        }

        // Tail
        for (; i < maxLength; i++) {
            if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetByte(address + i) == 0) {
                break;
            }
        }

        return i;
    }

    private static int memLengthNT2(long address, int maxLength) {
        if (CHECKS) {
            check(address);
        }
        return BITS64 ? strlen64NT2(address, maxLength) : strlen32NT2((int) address, maxLength);
    }

    private static int strlen64NT2(long address, int maxLength) {
        int i = 0;

        if (8 <= maxLength) {
            int misalignment = (int) address & 7;
            if (misalignment != 0) {
                // Align to 8 bytes
                for (int len = 8 - misalignment; i < len; i += 2) {
                    if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetShort(address + i) == 0) {
                        return i;
                    }
                }
            }

            // Aligned longs for performance
            for (; i <= maxLength - 8; i += 8) {
                if (mathHasZeroShort(org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetLong(address + i))) {
                    break;
                }
            }
        }

        // Tail
        for (; i < maxLength; i += 2) {
            if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetShort(address + i) == 0) {
                break;
            }
        }

        return i;
    }

    private static int strlen32NT2(long address, int maxLength) {
        int i = 0;

        if (4 <= maxLength) {
            int misalignment = (int) address & 3;
            if (misalignment != 0) {
                // Align to 4 bytes
                for (int len = 4 - misalignment; i < len; i += 2) {
                    if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetShort(address + i) == 0) {
                        return i;
                    }
                }
            }

            // Aligned longs for performance
            while (i <= maxLength - 4) {
                if (mathHasZeroShort(org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetInt(address + i))) {
                    break;
                }
                i += 4;
            }
        }

        // Tail
        for (; i < maxLength; i += 2) {
            if (org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memGetShort(address + i) == 0) {
                break;
            }
        }

        return i;
    }

    public static @Nullable ByteBuffer memByteBufferNT1Safe(long address) {
        return address == NULL ? null : memByteBuffer(address, memLengthNT1(address, Integer.MAX_VALUE));
    }

    public static @Nullable ByteBuffer memByteBufferNT1Safe(long address, int maxLength) {
        return address == NULL ? null : memByteBuffer(address, memLengthNT1(address, maxLength));
    }

    public static @Nullable ByteBuffer memByteBufferNT2Safe(long address) {
        return address == NULL ? null : memByteBufferNT2(address, Integer.MAX_VALUE - 1);
    }

    public static @Nullable ByteBuffer memByteBufferNT2Safe(long address, int maxLength) {
        return address == NULL ? null : memByteBufferNT2(address, maxLength);
    }

    public static @Nullable String memASCIISafe(long address) {
        return address == NULL ? null : memASCII(address, memLengthNT1(address, Integer.MAX_VALUE));
    }

    public static @Nullable String memASCIISafe(long address, int length) {
        return address == NULL ? null : memASCII(address, length);
    }

    public static @Nullable String memASCIISafe(@Nullable ByteBuffer buffer) {
        return buffer == null ? null : memASCII(memAddress(buffer), buffer.remaining());
    }

    public static @Nullable String memUTF8Safe(long address) {
        return address == NULL ? null
                : MultiReleaseTextDecoding.decodeUTF8(address, memLengthNT1(address, Integer.MAX_VALUE));
    }

    public static @Nullable String memUTF8Safe(long address, int length) {
        return address == NULL ? null : MultiReleaseTextDecoding.decodeUTF8(address, length);
    }

    public static @Nullable String memUTF8Safe(@Nullable ByteBuffer buffer) {
        return buffer == null ? null : MultiReleaseTextDecoding.decodeUTF8(memAddress(buffer), buffer.remaining());
    }

    public static @Nullable String memUTF16Safe(long address) {
        return address == NULL ? null : memUTF16(address, memLengthNT2(address, Integer.MAX_VALUE - 1) >> 1);
    }

    public static @Nullable String memUTF16Safe(long address, int length) {
        return address == NULL ? null : memUTF16(address, length);
    }

    public static @Nullable String memUTF16Safe(@Nullable ByteBuffer buffer) {
        return buffer == null ? null : memUTF16(memAddress(buffer), buffer.remaining() >> 1);
    }

    static ByteBuffer wrapBufferByte(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memByteBuffer(address, capacity);
    }

    static ShortBuffer wrapBufferShort(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memShortBuffer(address, capacity);
    }

    static CharBuffer wrapBufferChar(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memCharBuffer(address, capacity);
    }

    static IntBuffer wrapBufferInt(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memIntBuffer(address, capacity);
    }

    static LongBuffer wrapBufferLong(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memLongBuffer(address, capacity);
    }

    static FloatBuffer wrapBufferFloat(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memFloatBuffer(address, capacity);
    }

    static DoubleBuffer wrapBufferDouble(long address, int capacity) {
        return org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities.memDoubleBuffer(address, capacity);
    }

    // ---- generated delegation facade (from interface spec) ----
    // One-line forwards to org.lwjgl.system.MemoryUtil, sorted by name.
    // Regenerated cleanroom slice q-facet-v040-1335; do not hand-edit
    // ordering or wording here -- change the spec and re-emit.

    public static ByteBuffer memASCII(CharSequence text) { return MemoryUtil.memASCII(text); }
    public static ByteBuffer memASCII(CharSequence text, boolean nullTerminated) { return MemoryUtil.memASCII(text, nullTerminated); }
    public static String memASCII(ByteBuffer buffer) { return MemoryUtil.memASCII(buffer); }
    public static String memASCII(ByteBuffer buffer, int length) { return MemoryUtil.memASCII(buffer, length); }
    public static String memASCII(ByteBuffer buffer, int length, int offset) { return MemoryUtil.memASCII(buffer, length, offset); }
    public static String memASCII(long address) { return MemoryUtil.memASCII(address); }
    public static String memASCII(long address, int length) { return MemoryUtil.memASCII(address, length); }
    public static int memASCII(CharSequence text, boolean nullTerminated, ByteBuffer target) { return MemoryUtil.memASCII(text, nullTerminated, target); }
    public static int memASCII(CharSequence text, boolean nullTerminated, ByteBuffer target, int offset) { return MemoryUtil.memASCII(text, nullTerminated, target, offset); }
    public static long memAddress(Buffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(ByteBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(ByteBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress(CharBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(CharBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress(DoubleBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(DoubleBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress(FloatBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(FloatBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress(IntBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(IntBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress(LongBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(LongBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress(ShortBuffer buffer) { return MemoryUtil.memAddress(buffer); }
    public static long memAddress(ShortBuffer buffer, int position) { return MemoryUtil.memAddress(buffer, position); }
    public static long memAddress0(Buffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(ByteBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(CharBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(DoubleBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(FloatBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(IntBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(LongBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddress0(ShortBuffer buffer) { return MemoryUtil.memAddress0(buffer); }
    public static long memAddressSafe(@Nullable ByteBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static long memAddressSafe(@Nullable CharBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static long memAddressSafe(@Nullable DoubleBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static long memAddressSafe(@Nullable FloatBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static long memAddressSafe(@Nullable IntBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static long memAddressSafe(@Nullable LongBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static long memAddressSafe(@Nullable ShortBuffer buffer) { return MemoryUtil.memAddressSafe(buffer); }
    public static ByteBuffer memAlloc(int size) { return MemoryUtil.memAlloc(size); }
    public static DoubleBuffer memAllocDouble(int size) { return MemoryUtil.memAllocDouble(size); }
    public static FloatBuffer memAllocFloat(int size) { return MemoryUtil.memAllocFloat(size); }
    public static IntBuffer memAllocInt(int size) { return MemoryUtil.memAllocInt(size); }
    public static LongBuffer memAllocLong(int size) { return MemoryUtil.memAllocLong(size); }
    public static PointerBuffer memAllocPointer(int size) { return MemoryUtil.memAllocPointer(size); }
    public static ShortBuffer memAllocShort(int size) { return MemoryUtil.memAllocShort(size); }
    public static ByteBuffer memByteBuffer(CharBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); }
    public static ByteBuffer memByteBuffer(DoubleBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); }
    public static ByteBuffer memByteBuffer(FloatBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); }
    public static ByteBuffer memByteBuffer(IntBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); }
    public static ByteBuffer memByteBuffer(LongBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); }
    public static ByteBuffer memByteBuffer(ShortBuffer buffer) { return MemoryUtil.memByteBuffer(buffer); }
    public static ByteBuffer memByteBuffer(long address, int capacity) { return MemoryUtil.memByteBuffer(address, capacity); }
    public static ByteBuffer memByteBufferNT1(long address) { return MemoryUtil.memByteBufferNT1(address); }
    public static ByteBuffer memByteBufferNT1(long address, int maxLength) { return MemoryUtil.memByteBufferNT1(address, maxLength); }
    public static ByteBuffer memByteBufferNT2(long address) { return MemoryUtil.memByteBufferNT2(address); }
    public static ByteBuffer memByteBufferNT2(long address, int maxLength) { return MemoryUtil.memByteBufferNT2(address, maxLength); }
    public static ByteBuffer memCalloc(int num) { return MemoryUtil.memCalloc(num); }
    public static ByteBuffer memCalloc(int num, int size) { return MemoryUtil.memCalloc(num, size); }
    public static DoubleBuffer memCallocDouble(int num) { return MemoryUtil.memCallocDouble(num); }
    public static FloatBuffer memCallocFloat(int num) { return MemoryUtil.memCallocFloat(num); }
    public static IntBuffer memCallocInt(int num) { return MemoryUtil.memCallocInt(num); }
    public static LongBuffer memCallocLong(int num) { return MemoryUtil.memCallocLong(num); }
    public static PointerBuffer memCallocPointer(int num) { return MemoryUtil.memCallocPointer(num); }
    public static ShortBuffer memCallocShort(int num) { return MemoryUtil.memCallocShort(num); }
    public static CharBuffer memCharBuffer(long address, int capacity) { return MemoryUtil.memCharBuffer(address, capacity); }
    public static void memCopy(ByteBuffer src, ByteBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(CharBuffer src, CharBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(DoubleBuffer src, DoubleBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(FloatBuffer src, FloatBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(IntBuffer src, IntBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(LongBuffer src, LongBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(ShortBuffer src, ShortBuffer dst) { MemoryUtil.memCopy(src, dst); }
    public static void memCopy(long src, long dst, long bytes) { MemoryUtil.memCopy(src, dst, bytes); }
    public static DoubleBuffer memDoubleBuffer(long address, int capacity) { return MemoryUtil.memDoubleBuffer(address, capacity); }
    public static ByteBuffer memDuplicate(ByteBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static CharBuffer memDuplicate(CharBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static DoubleBuffer memDuplicate(DoubleBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static FloatBuffer memDuplicate(FloatBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static IntBuffer memDuplicate(IntBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static LongBuffer memDuplicate(LongBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static ShortBuffer memDuplicate(ShortBuffer buffer) { return MemoryUtil.memDuplicate(buffer); }
    public static FloatBuffer memFloatBuffer(long address, int capacity) { return MemoryUtil.memFloatBuffer(address, capacity); }
    public static void memFree(@Nullable Buffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable ByteBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable CharBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable DoubleBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable FloatBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable IntBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable LongBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static void memFree(@Nullable ShortBuffer ptr) { MemoryUtil.memFree(ptr); }
    public static long memGetAddress(long ptr) { return MemoryUtil.memGetAddress(ptr); }
    public static boolean memGetBoolean(long ptr) { return MemoryUtil.memGetBoolean(ptr); }
    public static byte memGetByte(long ptr) { return MemoryUtil.memGetByte(ptr); }
    public static long memGetCLong(long ptr) { return MemoryUtil.memGetCLong(ptr); }
    public static double memGetDouble(long ptr) { return MemoryUtil.memGetDouble(ptr); }
    public static float memGetFloat(long ptr) { return MemoryUtil.memGetFloat(ptr); }
    public static int memGetInt(long ptr) { return MemoryUtil.memGetInt(ptr); }
    public static long memGetLong(long ptr) { return MemoryUtil.memGetLong(ptr); }
    public static short memGetShort(long ptr) { return MemoryUtil.memGetShort(ptr); }
    public static IntBuffer memIntBuffer(long address, int capacity) { return MemoryUtil.memIntBuffer(address, capacity); }
    public static int memLengthASCII(CharSequence value, boolean nullTerminated) { return MemoryUtil.memLengthASCII(value, nullTerminated); }
    public static int memLengthNT1(ByteBuffer buffer) { return MemoryUtil.memLengthNT1(buffer); }
    public static int memLengthNT2(ByteBuffer buffer) { return MemoryUtil.memLengthNT2(buffer); }
    public static int memLengthUTF16(CharSequence value, boolean nullTerminated) { return MemoryUtil.memLengthUTF16(value, nullTerminated); }
    public static int memLengthUTF8(CharSequence value, boolean nullTerminated) { return MemoryUtil.memLengthUTF8(value, nullTerminated); }
    public static LongBuffer memLongBuffer(long address, int capacity) { return MemoryUtil.memLongBuffer(address, capacity); }
    public static PointerBuffer memPointerBuffer(long address, int capacity) { return MemoryUtil.memPointerBuffer(address, capacity); }
    public static void memPutAddress(long ptr, long value) { MemoryUtil.memPutAddress(ptr, value); }
    public static void memPutByte(long ptr, byte value) { MemoryUtil.memPutByte(ptr, value); }
    public static void memPutCLong(long ptr, long value) { MemoryUtil.memPutCLong(ptr, value); }
    public static void memPutDouble(long ptr, double value) { MemoryUtil.memPutDouble(ptr, value); }
    public static void memPutFloat(long ptr, float value) { MemoryUtil.memPutFloat(ptr, value); }
    public static void memPutInt(long ptr, int value) { MemoryUtil.memPutInt(ptr, value); }
    public static void memPutLong(long ptr, long value) { MemoryUtil.memPutLong(ptr, value); }
    public static void memPutShort(long ptr, short value) { MemoryUtil.memPutShort(ptr, value); }
    public static ByteBuffer memRealloc(@Nullable ByteBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static DoubleBuffer memRealloc(@Nullable DoubleBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static FloatBuffer memRealloc(@Nullable FloatBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static IntBuffer memRealloc(@Nullable IntBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static LongBuffer memRealloc(@Nullable LongBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static PointerBuffer memRealloc(@Nullable PointerBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static ShortBuffer memRealloc(@Nullable ShortBuffer ptr, int size) { return MemoryUtil.memRealloc(ptr, size); }
    public static void memSet(ByteBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(CharBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(DoubleBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(FloatBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(IntBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(LongBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(ShortBuffer ptr, int value) { MemoryUtil.memSet(ptr, value); }
    public static void memSet(long ptr, int value, long bytes) { MemoryUtil.memSet(ptr, value, bytes); }
    public static ShortBuffer memShortBuffer(long address, int capacity) { return MemoryUtil.memShortBuffer(address, capacity); }
    public static ByteBuffer memSlice(ByteBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static ByteBuffer memSlice(ByteBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static CharBuffer memSlice(CharBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static CharBuffer memSlice(CharBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static DoubleBuffer memSlice(DoubleBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static DoubleBuffer memSlice(DoubleBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static FloatBuffer memSlice(FloatBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static FloatBuffer memSlice(FloatBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static IntBuffer memSlice(IntBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static IntBuffer memSlice(IntBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static LongBuffer memSlice(LongBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static LongBuffer memSlice(LongBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static ShortBuffer memSlice(ShortBuffer buffer) { return MemoryUtil.memSlice(buffer); }
    public static ShortBuffer memSlice(ShortBuffer buffer, int offset, int capacity) { return MemoryUtil.memSlice(buffer, offset, capacity); }
    public static ByteBuffer memUTF16(CharSequence text) { return MemoryUtil.memUTF16(text); }
    public static ByteBuffer memUTF16(CharSequence text, boolean nullTerminated) { return MemoryUtil.memUTF16(text, nullTerminated); }
    public static String memUTF16(ByteBuffer buffer) { return MemoryUtil.memUTF16(buffer); }
    public static String memUTF16(ByteBuffer buffer, int length) { return MemoryUtil.memUTF16(buffer, length); }
    public static String memUTF16(ByteBuffer buffer, int length, int offset) { return MemoryUtil.memUTF16(buffer, length, offset); }
    public static String memUTF16(long address) { return MemoryUtil.memUTF16(address); }
    public static String memUTF16(long address, int length) { return MemoryUtil.memUTF16(address, length); }
    public static int memUTF16(CharSequence text, boolean nullTerminated, ByteBuffer target) { return MemoryUtil.memUTF16(text, nullTerminated, target); }
    public static int memUTF16(CharSequence text, boolean nullTerminated, ByteBuffer target, int offset) { return MemoryUtil.memUTF16(text, nullTerminated, target, offset); }
    public static ByteBuffer memUTF8(CharSequence text) { return MemoryUtil.memUTF8(text); }
    public static ByteBuffer memUTF8(CharSequence text, boolean nullTerminated) { return MemoryUtil.memUTF8(text, nullTerminated); }
    public static String memUTF8(ByteBuffer buffer) { return MemoryUtil.memUTF8(buffer); }
    public static String memUTF8(ByteBuffer buffer, int length) { return MemoryUtil.memUTF8(buffer, length); }
    public static String memUTF8(ByteBuffer buffer, int length, int offset) { return MemoryUtil.memUTF8(buffer, length, offset); }
    public static String memUTF8(long address) { return MemoryUtil.memUTF8(address); }
    public static String memUTF8(long address, int length) { return MemoryUtil.memUTF8(address, length); }
    public static int memUTF8(CharSequence text, boolean nullTerminated, ByteBuffer target) { return MemoryUtil.memUTF8(text, nullTerminated, target); }
    public static int memUTF8(CharSequence text, boolean nullTerminated, ByteBuffer target, int offset) { return MemoryUtil.memUTF8(text, nullTerminated, target, offset); }
    public static long nmemAlloc(long size) { return MemoryUtil.nmemAlloc(size); }
    public static long nmemAllocChecked(long size) { return MemoryUtil.nmemAllocChecked(size); }
    public static long nmemCalloc(long num, long size) { return MemoryUtil.nmemCalloc(num, size); }
    public static long nmemCallocChecked(long num, long size) { return MemoryUtil.nmemCallocChecked(num, size); }
    public static void nmemFree(long ptr) { MemoryUtil.nmemFree(ptr); }
    public static long nmemRealloc(long ptr, long size) { return MemoryUtil.nmemRealloc(ptr, size); }
    public static long nmemReallocChecked(long ptr, long size) { return MemoryUtil.nmemReallocChecked(ptr, size); }
}
