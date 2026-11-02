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
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * FFI bridge to the Rust renderer. Until M6 the renderer draws into its own debug window on
 * its own thread; the game window and OpenGL are left alone. Disable with
 * {@code -Drustvulkan.disable=true}.
 *
 * <p>The boundary is built to cross as rarely as possible:
 * <ul>
 *   <li>the camera is a struct in Rust's memory that Java writes every frame (seqlock, no call);</li>
 *   <li>world changes are batched by {@link FeedBuffer} and handed over with one critical
 *       {@code rv_submit} downcall per tick, which only copies the bytes.</li>
 * </ul>
 * Every call becomes a no-op once anything failed, so a native problem never takes the game down.
 */
public final class NativeRender {

    private static final String DISABLE_PROPERTY = "rustvulkan.disable";
    private static final String LIB_PROPERTY = "rustvulkan.lib";
    private static final int ERR_NOT_RUNNING = 4;

    /** Must match {@code native/src/camera.rs}. */
    /**
     * Sky state appended to the camera block, as floats (see {@code native/src/camera.rs}):
     * celestial angle; sky rgb; sunrise rgba (a = 0 when none); star brightness; rain strength;
     * moon phase; cloud rgb; cloud time (ticks + partial); cloud height; eye height above the
     * horizon; flags (1 = draw sky, 2 = clouds on, 4 = fancy clouds, 8 = coloured sky); the view
     * entity's eye height (vanilla draws sky and clouds relative to the feet).
     */
    static final int SKY_FLOATS = 19;
    private static final StructLayout CAMERA_LAYOUT = MemoryLayout.structLayout(
            ValueLayout.JAVA_INT.withName("seq"),
            MemoryLayout.paddingLayout(4),
            ValueLayout.JAVA_DOUBLE.withName("x"),
            ValueLayout.JAVA_DOUBLE.withName("y"),
            ValueLayout.JAVA_DOUBLE.withName("z"),
            ValueLayout.JAVA_FLOAT.withName("yaw"),
            ValueLayout.JAVA_FLOAT.withName("pitch"),
            ValueLayout.JAVA_FLOAT.withName("fov"),
            ValueLayout.JAVA_FLOAT.withName("viewDistance"),
            ValueLayout.JAVA_FLOAT.withName("fogRed"),
            ValueLayout.JAVA_FLOAT.withName("fogGreen"),
            ValueLayout.JAVA_FLOAT.withName("fogBlue"),
            MemoryLayout.paddingLayout(4),
            MemoryLayout.sequenceLayout(256, ValueLayout.JAVA_INT).withName("lightmap"),
            MemoryLayout.sequenceLayout(SKY_FLOATS, ValueLayout.JAVA_FLOAT).withName("sky"),
            MemoryLayout.paddingLayout(4));
    private static final long SKY_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("sky"));
    private static final long LIGHTMAP_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("lightmap"));
    private static final VarHandle CAM_SEQ = cameraField("seq");
    private static final VarHandle CAM_X = cameraField("x");
    private static final VarHandle CAM_Y = cameraField("y");
    private static final VarHandle CAM_Z = cameraField("z");
    private static final VarHandle CAM_YAW = cameraField("yaw");
    private static final VarHandle CAM_PITCH = cameraField("pitch");
    private static final VarHandle CAM_FOV = cameraField("fov");
    private static final VarHandle CAM_VIEW_DISTANCE = cameraField("viewDistance");
    private static final VarHandle CAM_FOG_RED = cameraField("fogRed");
    private static final VarHandle CAM_FOG_GREEN = cameraField("fogGreen");
    private static final VarHandle CAM_FOG_BLUE = cameraField("fogBlue");

    private static MethodHandle rvInit;
    private static MethodHandle rvSubmit;
    private static MethodHandle rvLastError;
    private static MethodHandle rvShutdown;
    private static MemorySegment camera;
    private static boolean loaded;
    private static boolean started;
    private static volatile boolean ready;

    private NativeRender() { }

    private static VarHandle cameraField(String name) {
        // Layout var handles take (segment, base offset); the base is always 0 here.
        return MethodHandles.insertCoordinates(CAMERA_LAYOUT.varHandle(MemoryLayout.PathElement.groupElement(name)), 1, 0L);
    }

    /** Loads the native library and binds its exports. Returns true when the library is usable. */
    public static synchronized boolean load() {
        if (loaded) {
            return true;
        }
        if (Boolean.getBoolean(DISABLE_PROPERTY)) {
            RustVulkanMod.LOGGER.info("Rust Vulkan disabled via -D{}", DISABLE_PROPERTY);
            return false;
        }
        try {
            Path library = resolveLibrary();
            SymbolLookup lookup = SymbolLookup.libraryLookup(library, Arena.ofShared());
            Linker linker = Linker.nativeLinker();
            rvInit = bind(linker, lookup, "rv_init", FunctionDescriptor.of(ValueLayout.JAVA_INT));
            // Short, never calls back into Java: skip the thread-state transition.
            rvSubmit = bind(linker, lookup, "rv_submit",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG),
                    Linker.Option.critical(false));
            rvLastError = bind(linker, lookup, "rv_last_error",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
            rvShutdown = bind(linker, lookup, "rv_shutdown", FunctionDescriptor.ofVoid());
            MethodHandle cameraBlock = bind(linker, lookup, "rv_camera_block", FunctionDescriptor.of(ValueLayout.ADDRESS));
            camera = ((MemorySegment) cameraBlock.invokeExact()).reinterpret(CAMERA_LAYOUT.byteSize());
            loaded = true;
            RustVulkanMod.LOGGER.info("Loaded native renderer from {}", library);
        } catch (Throwable t) {
            RustVulkanMod.LOGGER.error("Could not load the native renderer", t);
        }
        return loaded;
    }

    /**
     * Starts the render thread and opens the debug window. Call once loading has finished: a
     * window appearing during the Forge splash moves focus, which Cleanroom reports as key
     * events and which auto-answers (and then crashes) the splash's warning prompt.
     */
    public static synchronized void start() {
        if (!loaded || started) {
            return;
        }
        started = true;
        try {
            int rc = (int) rvInit.invokeExact();
            if (rc != 0) {
                RustVulkanMod.LOGGER.error("rv_init failed with code {}: {}", rc, lastError());
                return;
            }
            Runtime.getRuntime().addShutdownHook(new Thread(NativeRender::shutdown, "rustvulkan-shutdown"));
            ready = true;
            RustVulkanMod.LOGGER.info("Native renderer started");
        } catch (Throwable t) {
            RustVulkanMod.LOGGER.error("Could not start the native renderer", t);
        }
    }

    public static boolean ready() {
        return ready;
    }

    /**
     * Publishes the camera through shared memory (seqlock: odd while writing). Eye position,
     * yaw/pitch in degrees, vertical FOV in degrees, view distance in blocks, vanilla's fog colour
     * and its 256-entry lightmap ({@code EntityRenderer.lightmapColors}, copied as-is). Client thread only.
     */
    public static void camera(double x, double y, double z, float yaw, float pitch, float fov, float viewDistance,
            float fogRed, float fogGreen, float fogBlue, int[] lightmap, float[] sky) {
        if (!ready) {
            return;
        }
        int seq = (int) CAM_SEQ.getOpaque(camera);
        CAM_SEQ.setOpaque(camera, seq + 1);
        VarHandle.releaseFence();
        CAM_X.setOpaque(camera, x);
        CAM_Y.setOpaque(camera, y);
        CAM_Z.setOpaque(camera, z);
        CAM_YAW.setOpaque(camera, yaw);
        CAM_PITCH.setOpaque(camera, pitch);
        CAM_FOV.setOpaque(camera, fov);
        CAM_VIEW_DISTANCE.setOpaque(camera, viewDistance);
        CAM_FOG_RED.setOpaque(camera, fogRed);
        CAM_FOG_GREEN.setOpaque(camera, fogGreen);
        CAM_FOG_BLUE.setOpaque(camera, fogBlue);
        MemorySegment.copy(lightmap, 0, camera, ValueLayout.JAVA_INT, LIGHTMAP_OFFSET, 256);
        MemorySegment.copy(sky, 0, camera, ValueLayout.JAVA_FLOAT, SKY_OFFSET, SKY_FLOATS);
        CAM_SEQ.setRelease(camera, seq + 2);
    }

    /** Hands {@code length} bytes of feed records to Rust (copied before returning). */
    static void submit(MemorySegment records, long length) {
        if (!ready) {
            return;
        }
        try {
            int rc = (int) rvSubmit.invokeExact(records, length);
            if (rc == ERR_NOT_RUNNING) {
                ready = false;
                RustVulkanMod.LOGGER.info("Rust debug window closed; world feed stopped");
            } else if (rc != 0) {
                ready = false;
                RustVulkanMod.LOGGER.error("rv_submit failed with code {}: {}; native renderer stopped", rc, lastError());
            }
        } catch (Throwable t) {
            ready = false;
            RustVulkanMod.LOGGER.error("rv_submit failed; native renderer stopped", t);
        }
    }

    private static void shutdown() {
        if (ready) {
            ready = false;
            try {
                rvShutdown.invokeExact();
            } catch (Throwable ignored) {
                // JVM is going down anyway.
            }
        }
    }

    private static MethodHandle bind(Linker linker, SymbolLookup lookup, String name, FunctionDescriptor descriptor,
            Linker.Option... options) throws IOException {
        return linker.downcallHandle(
                lookup.find(name).orElseThrow(() -> new IOException(name + " not exported")), descriptor, options);
    }

    private static String lastError() {
        if (rvLastError == null) {
            return "<no detail>";
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment buf = arena.allocate(4096);
            long len = (long) rvLastError.invokeExact(buf, buf.byteSize());
            byte[] bytes = buf.asSlice(0, Math.min(len, buf.byteSize())).toArray(ValueLayout.JAVA_BYTE);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "<could not read native error: " + t + ">";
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
