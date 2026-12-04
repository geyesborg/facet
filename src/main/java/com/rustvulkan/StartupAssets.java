/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * The four textures {@code loading.rs} decodes for the splash, emitted from
 * {@code injectData} — the earliest point the feed ring exists. At that point
 * the resource manager and FML's mod list do not exist yet, and touching
 * {@code net.minecraft} classes could load them before every coremod's
 * transformer registered, so these read straight from the launch classpath:
 * the vanilla jar and FML's jar are both already on it. Construction's
 * {@code TAG_ASSET_ROOTS} generation re-emits the same paths through the
 * resource manager a moment later — this only covers the launch window, and
 * pack layering still wins as soon as the manager can serve them.
 */
final class StartupAssets {

    private static final int TAG_ASSET_FILE = 30;
    private static final int TAG_ASSET_FILE_DATA = 31;
    private static final int CHUNK = 1 << 20;
    private static final ValueLayout.OfInt I32 =
            ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    /** The defaults {@code loading.rs} falls back to — a splash.properties
     * override still arrives through the resource-manager emit. */
    private static final String[] FILES = {
        "assets/minecraft/textures/font/ascii.png",
        "assets/minecraft/textures/gui/title/mojang.png",
        "assets/fml/textures/gui/forge.png",
        "assets/minecraft/textures/gui/options_background.png",
    };

    private StartupAssets() { }

    /** Client/main thread only, after {@link NativeRender#start()} published the ring. */
    static void emit() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buffer = arena.allocate(8L << 20, 8);
            long position = 0;
            for (String path : FILES) {
                byte[] bytes = read(path);
                if (bytes == null) {
                    continue;
                }
                byte[] utf8 = path.getBytes(StandardCharsets.UTF_8);
                position = record(buffer, position, TAG_ASSET_FILE, 4 + utf8.length + 4);
                buffer.set(I32, position, utf8.length);
                position += 4;
                MemorySegment.copy(utf8, 0, buffer, ValueLayout.JAVA_BYTE, position, utf8.length);
                position += utf8.length;
                buffer.set(I32, position, bytes.length);
                position += 4;
                for (int off = 0; off < bytes.length; off += CHUNK) {
                    int n = Math.min(bytes.length - off, CHUNK);
                    position = record(buffer, position, TAG_ASSET_FILE_DATA, 4 + utf8.length + 4 + n);
                    buffer.set(I32, position, utf8.length);
                    position += 4;
                    MemorySegment.copy(utf8, 0, buffer, ValueLayout.JAVA_BYTE, position, utf8.length);
                    position += utf8.length;
                    buffer.set(I32, position, off);
                    position += 4;
                    MemorySegment.copy(bytes, off, buffer, ValueLayout.JAVA_BYTE, position, n);
                    position += n;
                }
            }
            NativeRender.submit(buffer, position);
        } catch (Throwable t) {
            // Launch must never hinge on the early splash emit.
            t.printStackTrace();
        }
    }

    /** Writes the {@code [u32 tag][u32 payloadLen]} header; returns the payload offset. */
    private static long record(MemorySegment buffer, long position, int tag, int payload) {
        buffer.set(I32, position, tag);
        buffer.set(I32, position + 4, payload);
        return position + 8;
    }

    private static byte[] read(String path) {
        try (InputStream in = StartupAssets.class.getClassLoader().getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }
}
