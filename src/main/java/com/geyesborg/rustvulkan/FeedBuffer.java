/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/**
 * Off-heap batch of world-feed records (format in {@code native/src/protocol.rs}). Records
 * accumulate during a tick and go to Rust in one {@link NativeRender#submit} call; if the
 * buffer fills up mid-tick it is submitted early. Client thread only.
 */
final class FeedBuffer {

    static final int TAG_PALETTE_SECTION = 1;
    static final int TAG_DIRECT_SECTION = 2;
    static final int TAG_CLEAR_SECTION = 3;
    static final int TAG_UNLOAD_CHUNK = 4;
    static final int TAG_RESET = 5;
    static final int TAG_UNIFORM_SECTION = 6;
    static final int TAG_STATE_DEF = 7;
    static final int TAG_SET_BLOCK = 8;
    static final int TAG_ASSET_ROOTS = 9;
    static final int TAG_OVERRIDES = 10;
    static final int TAG_BIOME = 11;
    static final int TAG_CHUNK_BIOMES = 12;
    static final int TAG_TINTS = 13;
    static final int TAG_COLUMN_COLORS = 14;
    static final int TAG_SECTION_LIGHT = 15;
    /** Diagnostic: Rust logs its light matrix at a block position. */
    static final int TAG_PROBE = 16;
    /** A compiled GL display list's geometry: list, mode, vertexCount, stride, elements, bytes. */
    static final int TAG_GL_LIST = 17;
    /** Start of a rendered frame's entity draws. */
    static final int TAG_FRAME = 18;
    /** One display-list call: list, texture, modelview[16], rgba, lightmap xy. */
    static final int TAG_LIST_CALL = 19;

    private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfLong I64 = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final long CAPACITY = 2L << 20;

    private final MemorySegment buffer = Arena.ofAuto().allocate(CAPACITY, 8);
    private long position;

    /** Starts a record that needs {@code bytes} bytes in total, submitting what's queued if it wouldn't fit. */
    FeedBuffer begin(int tag, long bytes) {
        if (position + bytes > CAPACITY) {
            flush();
        }
        return putInt(tag);
    }

    FeedBuffer putInt(int value) {
        buffer.set(I32, position, value);
        position += 4;
        return this;
    }

    /** {@code u32} length, then the bytes (UTF-8 for strings). */
    FeedBuffer putString(byte[] utf8) {
        putInt(utf8.length);
        MemorySegment.copy(utf8, 0, buffer, ValueLayout.JAVA_BYTE, position, utf8.length);
        position += utf8.length;
        return this;
    }

    /** Raw bytes, no length prefix. */
    FeedBuffer putBytes(byte[] bytes) {
        MemorySegment.copy(bytes, 0, buffer, ValueLayout.JAVA_BYTE, position, bytes.length);
        position += bytes.length;
        return this;
    }

    FeedBuffer putInts(int[] values, int count) {
        MemorySegment.copy(values, 0, buffer, I32, position, count);
        position += 4L * count;
        return this;
    }

    FeedBuffer putLongs(long[] values) {
        MemorySegment.copy(values, 0, buffer, I64, position, values.length);
        position += 8L * values.length;
        return this;
    }

    /** Drops everything queued (used before a world reset, which supersedes it). */
    void discard() {
        position = 0;
    }

    void flush() {
        if (position > 0) {
            NativeRender.submit(buffer, position);
            position = 0;
        }
    }

}
