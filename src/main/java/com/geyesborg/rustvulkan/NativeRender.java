/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

import com.cleanroommc.client.sdl.Compositor;
import com.cleanroommc.client.sdl.NativeWindow;
import com.cleanroommc.client.sdl.SDL;
import com.cleanroommc.client.sdl.Window;

/**
 * FFI bridge to the Rust renderer. Lazily attaches to Cleanroom's SDL window on the first
 * frame, then takes over presentation: every call to {@link #frame} presents a Vulkan frame
 * instead of letting {@code SDL_GL_SwapWindow} run.
 *
 * <p>The GL context stays alive — vanilla code that still issues GL commands keeps working
 * (its output just never reaches the screen). Disable with {@code -Drustvulkan.disable=true}.
 */
public final class NativeRender {

    private static final String DISABLE_PROPERTY = "rustvulkan.disable";
    private static final String LIB_PROPERTY = "rustvulkan.lib";

    private static MethodHandle rvInit;
    private static MethodHandle rvFrame;
    private static volatile boolean failed;
    private static volatile boolean ready;

    private NativeRender() { }

    /** Loads the native library and resolves its symbols. Safe to call more than once. */
    public static void load() {
        if (Boolean.getBoolean(DISABLE_PROPERTY)) {
            RustVulkanMod.LOGGER.info("Rust Vulkan disabled via -D{}", DISABLE_PROPERTY);
            return;
        }
        if (rvInit != null || failed) {
            return;
        }
        try {
            Path library = resolveLibrary();
            Arena arena = Arena.ofConfined();
            SymbolLookup lookup = SymbolLookup.libraryLookup(library, arena);
            Linker linker = Linker.nativeLinker();
            rvInit = linker.downcallHandle(
                    lookup.find("rv_init").orElseThrow(() -> new IOException("rv_init not exported")),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            rvFrame = linker.downcallHandle(
                    lookup.find("rv_frame").orElseThrow(() -> new IOException("rv_frame not exported")),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            RustVulkanMod.LOGGER.info("Loaded native renderer from {}", library);
        } catch (Throwable t) {
            failed = true;
            RustVulkanMod.LOGGER.error("Could not load the native renderer", t);
        }
    }

    /**
     * Called by the swap-buffers mixin every frame. Returns true when Rust presented, in
     * which case the GL swap must be skipped. Returns false on any problem so GL keeps
     * presenting and the game stays playable.
     */
    public static boolean frame(int width, int height) {
        if (failed || rvFrame == null) {
            return false;
        }
        if (!ready) {
            attach(width, height);
            if (!ready) {
                return false;
            }
        }
        try {
            return (int) rvFrame.invokeExact(width, height) != 0;
        } catch (Throwable t) {
            failed = true;
            RustVulkanMod.LOGGER.error("Native render failed; staying on OpenGL", t);
            return false;
        }
    }

    private static synchronized void attach(int width, int height) {
        if (ready || failed) {
            return;
        }
        try {
            Window window = SDL.window();
            NativeWindow nativeWindow = window.nativeWindow();
            if (nativeWindow.compositor() != Compositor.WIN32 || !nativeWindow.known()) {
                failed = true;
                RustVulkanMod.LOGGER.error("Rust Vulkan only supports Win32 windows so far (got {})", nativeWindow.compositor());
                return;
            }
            int rc = (int) rvInit.invokeExact(nativeWindow.handle(), 0L, width, height);
            if (rc != 0) {
                failed = true;
                RustVulkanMod.LOGGER.error("rv_init failed with code {}", rc);
                return;
            }
            ready = true;
            RustVulkanMod.LOGGER.info("Vulkan took over presentation of window {:#x}", nativeWindow.handle());
        } catch (Throwable t) {
            failed = true;
            RustVulkanMod.LOGGER.error("Could not attach the renderer to the window", t);
        }
    }

    private static Path resolveLibrary() throws IOException {
        String override = System.getProperty(LIB_PROPERTY);
        if (override != null) {
            return Paths.get(override);
        }
        String fileName = System.mapLibraryName("rustvulkan");
        try (InputStream in = NativeRender.class.getResourceAsStream("/natives/" + fileName)) {
            if (in == null) {
                throw new IOException("natives/" + fileName + " is missing from the mod jar");
            }
            Path extracted = Files.createTempDirectory("rustvulkan-").resolve(fileName);
            Files.copy(in, extracted, StandardCopyOption.REPLACE_EXISTING);
            extracted.toFile().deleteOnExit();
            return extracted;
        }
    }

}
