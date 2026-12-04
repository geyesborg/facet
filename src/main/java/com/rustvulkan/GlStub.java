/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.cleanroommc.lwjgly.spi.WindowBridge;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.MemoryUtil;

/**
 * GL-less mode: LWJGL's OpenGL entry points resolve into the native renderer's
 * software GL ({@code native/src/gl_stub.rs}) instead of a driver, so the game
 * runs without any GL context. Everything visible already comes from captured
 * records; the stub only keeps Java's view of GL consistent (queries, object
 * names, uploaded pixels). Cleanroom's SDL window is then created without
 * OpenGL and stays hidden ({@code MinecraftMixin}).
 *
 * <p>On by default; the {@code gl} word in {@code rustvulkan-debug.txt} or
 * {@code -Drustvulkan.gl=true} keeps a real GL context instead.
 */
public final class GlStub {

    /** Requested for this session; {@link #active()} once LWJGL is bound to the stub. */
    public static final boolean REQUESTED = requested();

    private static volatile GLCapabilities capabilities;
    /** Plain (non-volatile) copy of {@link #active()} for per-call checks: set once at
     * install on the client thread, which makes nearly all GL calls. */
    public static boolean on;

    private GlStub() {
    }

    /** On by default; the {@code gl} word in {@code rustvulkan-debug.txt} or
     * {@code -Drustvulkan.gl=true} keeps a real driver context (debugging, or mods
     * that need real GL results). */
    private static boolean requested() {
        if (Boolean.getBoolean("rustvulkan.gl")) {
            return false;
        }
        try {
            return !Arrays.asList(Files.readString(Path.of("rustvulkan-debug.txt")).split("\\s+")).contains("gl");
        } catch (IOException e) {
            return true;
        }
    }

    public static boolean active() {
        return capabilities != null;
    }

    /** Binds LWJGL to the stub (once) and makes it current on this thread. */
    public static synchronized void install() {
        if (capabilities == null) {
            GL.destroy(); // the default provider (the system GL library) has no context to serve
            GL.create(new FunctionProvider() {
                @Override
                public long getFunctionAddress(ByteBuffer functionName) {
                    return NativeRender.glProcAddress(MemoryUtil.memAddress(functionName));
                }
            });
            capabilities = GL.createCapabilities();
            on = true;
            // Marks this thread's stub context as the publisher and primes the
            // shared block GlState reads. GlMirror stays dormant in stub mode —
            // the block primes GL-spec defaults itself (pub_attrib).
            com.rustvulkan.gl.GlState.attach();
            RustVulkanMod.LOGGER.info("GL-less: OpenGL resolves to the native stub; no GL context exists");
        }
        GL.setCapabilities(capabilities);
    }

    public static void makeCurrent() {
        GL.setCapabilities(capabilities);
    }

    public static void release() {
        GL.setCapabilities(null);
    }

    /** A shared context is the stub's capabilities on whichever thread made it current. */
    public static WindowBridge.SharedContext sharedContext() {
        return new WindowBridge.SharedContext() {
            private volatile Thread owner;

            @Override
            public boolean isCurrent() {
                return owner == Thread.currentThread();
            }

            @Override
            public void makeCurrent() {
                owner = Thread.currentThread();
                GL.setCapabilities(capabilities);
            }

            @Override
            public void release() {
                if (owner == Thread.currentThread()) {
                    owner = null;
                    GL.setCapabilities(null);
                }
            }

            @Override
            public void close() {
                release();
            }
        };
    }
}
