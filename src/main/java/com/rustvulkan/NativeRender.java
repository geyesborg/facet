/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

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
import java.nio.ByteOrder;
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
 *   <li>world changes are batched by {@link FeedBuffer} and published straight into a shared
 *       ring in Rust's memory — a submit copies the records in and bumps one cursor.</li>
 * </ul>
 * Every call becomes a no-op once anything failed, so a native problem never takes the game down.
 */
public final class NativeRender {

    private static final String DISABLE_PROPERTY = "rustvulkan.disable";
    private static final String LIB_PROPERTY = "rustvulkan.lib";

    /** Must match {@code native/src/camera.rs}. */
    /**
     * Sky state appended to the camera block, as floats (see {@code native/src/camera.rs}):
     * celestial angle; sky rgb; sunrise rgba (a = 0 when none); star brightness; rain strength;
     * moon phase; cloud rgb; cloud time (ticks + partial); cloud height; eye height above the
     * horizon; flags (1 = draw sky, 2 = clouds on, 4 = fancy clouds, 8 = coloured sky); the view
     * entity's eye height (vanilla draws sky and clouds relative to the feet).
     */
    static final int SKY_FLOATS = 19;
    /** Lightmap scalars: sun, flicker, lightning, end, night vision, gamma, boss fade,
     * reserved, then the 16-entry dimension light table. Rust rebuilds the 16x16 texture. */
    static final int LIGHTMAP_PARAMS = 24;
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
            MemoryLayout.sequenceLayout(LIGHTMAP_PARAMS, ValueLayout.JAVA_FLOAT).withName("lightmapParams"),
            MemoryLayout.sequenceLayout(SKY_FLOATS, ValueLayout.JAVA_FLOAT).withName("sky"),
            MemoryLayout.paddingLayout(4),
            MemoryLayout.sequenceLayout(16, ValueLayout.JAVA_FLOAT).withName("view"),
            MemoryLayout.sequenceLayout(3, ValueLayout.JAVA_FLOAT).withName("offset"),
            MemoryLayout.paddingLayout(4),
            MemoryLayout.sequenceLayout(8, ValueLayout.JAVA_FLOAT).withName("worldFog"),
            MemoryLayout.sequenceLayout(8, ValueLayout.JAVA_FLOAT).withName("skyFog"),
            // Rust-owned word: debug-window surface size packed `width << 32 | height`.
            // Not part of Java's seqlock writes; read via surfaceSize().
            ValueLayout.JAVA_LONG.withName("surfaceSize"));
    private static final long WORLD_FOG_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("worldFog"));
    private static final long SKY_FOG_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("skyFog"));
    private static final long SURFACE_SIZE_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("surfaceSize"));

    /** Debug-window surface size packed `width << 32 | height`; 0 until the Rust
     *  surface is configured. When the GL window stops being the GUI layout
     *  authority, ScaledResolution/viewport math should source this instead. */
    public static long surfaceSize() {
        return camera == null ? 0 : camera.get(ValueLayout.JAVA_LONG, SURFACE_SIZE_OFFSET);
    }
    private static final long VIEW_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("view"));
    private static final long OFFSET_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("offset"));
    private static final long SKY_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("sky"));
    private static final long LIGHTMAP_PARAMS_OFFSET = CAMERA_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("lightmapParams"));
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

    /** Feed block layout — must match {@code native/src/feed.rs}'s {@code FeedBlock}:
     * u64 cursors and counters, then the ring's byte storage. */
    private static final long FEED_CAP = 8L << 20;
    private static final long EXPECTED_ABI = 2;
    private static final StructLayout FEED_LAYOUT = MemoryLayout.structLayout(
            ValueLayout.JAVA_LONG.withName("write"),
            ValueLayout.JAVA_LONG.withName("read"),
            ValueLayout.JAVA_LONG.withName("corrupt"),
            ValueLayout.JAVA_LONG.withName("invalid"),
            ValueLayout.JAVA_LONG.withName("abi"),
            MemoryLayout.paddingLayout(24),
            MemoryLayout.sequenceLayout(FEED_CAP, ValueLayout.JAVA_BYTE).withName("data"));
    private static final long FEED_ABI = FEED_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("abi"));
    private static final long FEED_DATA = FEED_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("data"));
    private static final VarHandle FEED_WRITE = feedField("write");
    private static final VarHandle FEED_READ = feedField("read");
    private static final VarHandle FEED_CORRUPT = feedField("corrupt");
    private static final VarHandle FEED_INVALID = feedField("invalid");
    private static final ValueLayout.OfInt I32 =
            ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    /** Loading-screen block (`loading.rs` {@code LoadingBlock}): seqlock-published snapshot. */
    private static final long LOADING_CAP = 64L * 1024;
    private static final StructLayout LOADING_LAYOUT = MemoryLayout.structLayout(
            ValueLayout.JAVA_INT.withName("seq"),
            ValueLayout.JAVA_INT.withName("len"),
            ValueLayout.JAVA_INT.withName("finished"),
            MemoryLayout.paddingLayout(4),
            MemoryLayout.sequenceLayout(LOADING_CAP, ValueLayout.JAVA_BYTE).withName("data"));
    private static final long LOADING_DATA = LOADING_LAYOUT.byteOffset(MemoryLayout.PathElement.groupElement("data"));
    private static final VarHandle LOADING_SEQ = loadingField("seq");
    private static final VarHandle LOADING_LEN = loadingField("len");
    private static final VarHandle LOADING_FINISHED = loadingField("finished");

    private static MethodHandle rvInit;
    private static MethodHandle rvLastError;
    private static MethodHandle rvShutdown;
    private static MethodHandle rvGlProcAddress;
    private static MethodHandle rvScreenshot;
    private static MethodHandle rvGlStateBlock;
    private static MethodHandle rvGlStateBlockSize;
    private static MemorySegment camera;
    private static MemorySegment loading;
    private static MemorySegment feed;
    /** The shared input block, or null until {@link #load} binds it. */
    private static MemorySegment input;
    /** The stub's published GL-state block, or null outside GL-less mode. */
    private static MemorySegment glState;
    private static boolean glStateTried;
    /** Java's copy of the published write cursor; cursors are monotonic byte counts. */
    private static long writeCursor;
    private static long seenCorrupt;
    private static long seenInvalid;
    private static long lastRescue;
    private static boolean loaded;
    private static boolean started;
    private static volatile boolean ready;

    private NativeRender() { }

    private static VarHandle cameraField(String name) {
        // Layout var handles take (segment, base offset); the base is always 0 here.
        return MethodHandles.insertCoordinates(CAMERA_LAYOUT.varHandle(MemoryLayout.PathElement.groupElement(name)), 1, 0L);
    }

    private static VarHandle feedField(String name) {
        return MethodHandles.insertCoordinates(FEED_LAYOUT.varHandle(MemoryLayout.PathElement.groupElement(name)), 1, 0L);
    }

    private static VarHandle loadingField(String name) {
        return MethodHandles.insertCoordinates(LOADING_LAYOUT.varHandle(MemoryLayout.PathElement.groupElement(name)), 1, 0L);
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
            rvLastError = bind(linker, lookup, "rv_last_error",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
            rvShutdown = bind(linker, lookup, "rv_shutdown", FunctionDescriptor.ofVoid());
            rvGlProcAddress = bind(linker, lookup, "rv_gl_proc_address",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            rvScreenshot = bind(linker, lookup, "rv_screenshot", FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            rvGlStateBlock = bind(linker, lookup, "rv_gl_state_block", FunctionDescriptor.of(ValueLayout.ADDRESS));
            rvGlStateBlockSize = bind(linker, lookup, "rv_gl_state_block_size", FunctionDescriptor.of(ValueLayout.JAVA_LONG));
            MethodHandle loadingBlockSize = bind(linker, lookup, "rv_loading_block_size", FunctionDescriptor.of(ValueLayout.JAVA_LONG));
            long loadingSize = (long) loadingBlockSize.invokeExact();
            if (loadingSize != LOADING_LAYOUT.byteSize()) {
                throw new IOException("loading block is " + loadingSize + " bytes, expected " + LOADING_LAYOUT.byteSize());
            }
            MethodHandle loadingBlock = bind(linker, lookup, "rv_loading_block", FunctionDescriptor.of(ValueLayout.ADDRESS));
            loading = ((MemorySegment) loadingBlock.invokeExact()).reinterpret(loadingSize);
            MethodHandle cameraBlock = bind(linker, lookup, "rv_camera_block", FunctionDescriptor.of(ValueLayout.ADDRESS));
            camera = ((MemorySegment) cameraBlock.invokeExact()).reinterpret(CAMERA_LAYOUT.byteSize());
            // ABI handshake before anything touches the block: a stale dll gets refused.
            MethodHandle abiVersion = bind(linker, lookup, "rv_abi_version", FunctionDescriptor.of(ValueLayout.JAVA_LONG));
            long abi = (long) abiVersion.invokeExact();
            if (abi != EXPECTED_ABI) {
                throw new IOException("native feed ABI " + abi + " != expected " + EXPECTED_ABI);
            }
            MethodHandle feedBlockSize = bind(linker, lookup, "rv_feed_block_size", FunctionDescriptor.of(ValueLayout.JAVA_LONG));
            long size = (long) feedBlockSize.invokeExact();
            if (size != FEED_LAYOUT.byteSize()) {
                throw new IOException("feed block is " + size + " bytes, expected " + FEED_LAYOUT.byteSize());
            }
            MethodHandle feedBlock = bind(linker, lookup, "rv_feed_block", FunctionDescriptor.of(ValueLayout.ADDRESS));
            feed = ((MemorySegment) feedBlock.invokeExact()).reinterpret(size);
            MethodHandle inputBlockSize = bind(linker, lookup, "rv_input_block_size", FunctionDescriptor.of(ValueLayout.JAVA_LONG));
            MethodHandle inputBlock = bind(linker, lookup, "rv_input_block", FunctionDescriptor.of(ValueLayout.ADDRESS));
            input = ((MemorySegment) inputBlock.invokeExact()).reinterpret((long) inputBlockSize.invokeExact());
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
            if (feed.get(ValueLayout.JAVA_LONG, FEED_ABI) != EXPECTED_ABI) {
                RustVulkanMod.LOGGER.error("native feed did not publish ABI {}", EXPECTED_ABI);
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

    /** Publishes the native loading-screen snapshot through shared memory
     * (seqlock: odd while writing; no FFI call). The first one turns it on.
     * Single writer: the loading thread. */
    static void loadingSet(String payload) {
        if (!loaded || loading == null) {
            return;
        }
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        int len = (int) Math.min(bytes.length, LOADING_CAP);
        int seq = (int) LOADING_SEQ.getOpaque(loading);
        LOADING_SEQ.setOpaque(loading, seq + 1);
        VarHandle.releaseFence();
        MemorySegment.copy(bytes, 0, loading, ValueLayout.JAVA_BYTE, LOADING_DATA, len);
        LOADING_LEN.setOpaque(loading, len);
        LOADING_SEQ.setRelease(loading, seq + 2);
    }

    /** Hands the window to real frames (a flag in the same block). */
    static void loadingFinish() {
        if (loaded && loading != null) {
            LOADING_FINISHED.setRelease(loading, 1);
        }
    }

    /** The shared {@code InputBlock} segment, or null when the native library is absent. */
    public static MemorySegment inputBlock() {
        return input;
    }

    /** The next frame Rust presents, as an RGB image (F2 screenshots), or null when
     * the renderer isn't running or nothing was presented within a second. */
    public static java.awt.image.BufferedImage screenshot() {
        if (!ready || rvScreenshot == null) {
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment size = arena.allocate(ValueLayout.JAVA_INT, 2);
            int rc = (int) rvScreenshot.invokeExact(MemorySegment.NULL, 0L, size, 1000);
            if (rc != 2) {
                return null; // timed out: nothing presented
            }
            int width = size.getAtIndex(ValueLayout.JAVA_INT, 0);
            int height = size.getAtIndex(ValueLayout.JAVA_INT, 1);
            MemorySegment pixels = arena.allocate((long) width * height * 4);
            if ((int) rvScreenshot.invokeExact(pixels, pixels.byteSize(), size, 1000) != 0) {
                return null;
            }
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(width, height,
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    long at = ((long) y * width + x) * 4;
                    row[x] = (pixels.get(ValueLayout.JAVA_BYTE, at) & 0xFF) << 16
                            | (pixels.get(ValueLayout.JAVA_BYTE, at + 1) & 0xFF) << 8
                            | pixels.get(ValueLayout.JAVA_BYTE, at + 2) & 0xFF;
                }
                image.setRGB(0, y, width, 1, row, 0, width);
            }
            return image;
        } catch (Throwable t) {
            RustVulkanMod.LOGGER.warn("Rust screenshot failed", t);
            return null;
        }
    }

    /** The stub's GL-state block for {@code GlState} reads in GL-less mode, or
     * null. The first call must come from the GL-owning thread:
     * {@code rv_gl_state_block} marks that thread's context as the publisher. */
    public static synchronized MemorySegment glState() {
        if (glState == null && !glStateTried && rvGlStateBlock != null) {
            glStateTried = true;
            try {
                long size = (long) rvGlStateBlockSize.invokeExact();
                if (size != com.rustvulkan.gl.GlState.BYTE_SIZE) {
                    throw new IOException("GL state block is " + size + " bytes, expected "
                            + com.rustvulkan.gl.GlState.BYTE_SIZE);
                }
                glState = ((MemorySegment) rvGlStateBlock.invokeExact()).reinterpret(size);
            } catch (Throwable t) {
                RustVulkanMod.LOGGER.error("Could not bind the GL state block", t);
            }
        }
        return glState;
    }

    /** The software-GL entry point for a NUL-terminated function name ({@link GlStub}). */
    public static long glProcAddress(long name) {
        try {
            return (long) rvGlProcAddress.invokeExact(name);
        } catch (Throwable t) {
            throw new IllegalStateException("rv_gl_proc_address failed", t);
        }
    }

    /**
     * Publishes the camera through shared memory (seqlock: odd while writing). Eye position,
     * yaw/pitch in degrees, vertical FOV in degrees, view distance in blocks, vanilla's fog colour
     * and the lightmap scalars Rust regenerates the 16x16 texture from. Client thread only.
     */
    public static void camera(double x, double y, double z, float yaw, float pitch, float fov, float viewDistance,
            float fogRed, float fogGreen, float fogBlue, float[] lightmapParams, float[] sky, float[] view, float[] offset) {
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
        MemorySegment.copy(lightmapParams, 0, camera, ValueLayout.JAVA_FLOAT, LIGHTMAP_PARAMS_OFFSET, LIGHTMAP_PARAMS);
        MemorySegment.copy(sky, 0, camera, ValueLayout.JAVA_FLOAT, SKY_OFFSET, SKY_FLOATS);
        MemorySegment.copy(view, 0, camera, ValueLayout.JAVA_FLOAT, VIEW_OFFSET, 16);
        MemorySegment.copy(offset, 0, camera, ValueLayout.JAVA_FLOAT, OFFSET_OFFSET, 3);
        CAM_SEQ.setRelease(camera, seq + 2);
    }

    /**
     * Publishes one 8-float GL fog snapshot ({@code FogCapture}) through the same seqlock.
     * {@code value[0]} mode, [1..2] linear range, [3] density, [4..6] colour, [7] radial flag.
     */
    static void fogState(boolean sky, float[] value) {
        if (!ready) {
            return;
        }
        if (value == null || value.length != 8) {
            return;
        }
        int seq = (int) CAM_SEQ.getOpaque(camera);
        CAM_SEQ.setOpaque(camera, seq + 1);
        VarHandle.releaseFence();
        MemorySegment.copy(value, 0, camera, ValueLayout.JAVA_FLOAT, sky ? SKY_FOG_OFFSET : WORLD_FOG_OFFSET, 8);
        CAM_SEQ.setRelease(camera, seq + 2);
    }

    /** Both fog channels back to the unpublished sentinel in one seqlock write. */
    static void resetFogState() {
        if (!ready) {
            return;
        }
        int seq = (int) CAM_SEQ.getOpaque(camera);
        CAM_SEQ.setOpaque(camera, seq + 1);
        VarHandle.releaseFence();
        camera.set(ValueLayout.JAVA_FLOAT, WORLD_FOG_OFFSET, -1.0f);
        camera.set(ValueLayout.JAVA_FLOAT, SKY_FOG_OFFSET, -1.0f);
        CAM_SEQ.setRelease(camera, seq + 2);
    }

    /**
     * Publishes {@code length} bytes of staged records into the shared ring: each record
     * copies in whole, the ring tail gets a {@code TAG_PAD} header when the next record
     * wouldn't fit contiguously, and the write cursor bumps once at the end. Space ahead
     * of the reader is never reused; if the reader is a whole ring behind (a stall, not
     * load) the chunk drops and a full resend recovers instead of blocking the tick.
     */
    /** The recovery's own resend flushes through here; it must not recurse into another recovery. */
    private static boolean recovering;
    private static long lastFullRecovery = System.nanoTime() - 3_000_000_000L;
    private static long lastRingFullLog;
    private static long ringFullDrops;

    /**
     * Rust is behind by more than three quarters of the ring: its event loop is
     * stalled (Windows runs a modal loop while the window is dragged or resized)
     * or far slower than Java. Frame capture skips whole frames until it catches
     * up, which is lossless (nothing goes out half-written), instead of
     * overflowing the ring and forcing a full resync.
     */
    static boolean backlogged() {
        return ready && freeSpace() < FEED_CAP / 4;
    }

    /** Ring bytes the consumer hasn't claimed yet (0 until the feed exists). Producers
     * pace against this minus their staged bytes so a large commit lands in space that
     * will still be free — see {@link FeedBuffer#headroom()}. */
    static long freeSpace() {
        return ready ? FEED_CAP - (writeCursor - (long) FEED_READ.getAcquire(feed)) : 0;
    }

    /**
     * Deferred drop-recovery request: {@code 1} = decode rejects (dedup caches clear
     * so records re-emit), {@code 2} = framing broke or a batch was dropped (full
     * resend). Set here and by {@link #pollRescue}; {@link FeedBuffer#flush()} drains
     * it through {@link #drainRescue()} after {@link #submit} returns and the staging
     * cursor resets — recovery emits records itself, so running it mid-submit would
     * rewrite the staging buffer this method is still copying (or, on the ring-full
     * path, append records the dropped batch silently discards).
     */
    private static int rescueKind;

    /** Ring bytes {@code length} bytes of framed records occupy from {@code startAt},
     * including dead wrap padding. Also validates the batch's framing. Package-visible
     * for the bridge check. */
    static long ringBytesNeeded(MemorySegment records, long length, long startAt) {
        long needed = 0;
        long src = 0;
        long at = startAt;
        while (src < length) {
            if (src + 8 > length) {
                throw new IllegalArgumentException("feed batch framing broke at +" + src
                        + " of " + length + " bytes (truncated header)");
            }
            long record = 8 + Integer.toUnsignedLong(records.get(I32, src + 4));
            if (src + record > length) {
                throw new IllegalArgumentException("feed batch framing broke at +" + src
                        + " of " + length + " bytes (declared " + (record - 8) + " payload)");
            }
            long contig = FEED_CAP - at;
            if (contig < record) {
                needed += contig;
                at = 0;
            }
            needed += record;
            at += record;
            if (at == FEED_CAP) {
                at = 0;
            }
            src += record;
        }
        return needed;
    }

    static void submit(MemorySegment records, long length) {
        if (!ready || length <= 0) {
            return;
        }
        try {
            long w = writeCursor;
            long startAt = w % FEED_CAP;
            // Padding a short ring tail consumes real ring space too. Charge it
            // before deciding whether the batch fits; otherwise a wrap can
            // overwrite unread records even though length <= free.
            long needed;
            try {
                needed = ringBytesNeeded(records, length, startAt);
            } catch (IllegalArgumentException bad) {
                RustVulkanMod.LOGGER.error("{}: resyncing", bad.getMessage());
                rescueKind = 2;
                return;
            }
            long free = FEED_CAP - (writeCursor - (long) FEED_READ.getAcquire(feed));
            if (needed > free) {
                // A stalled consumer can reject every frame's batch for hours; report
                // the drops as a periodic count instead of one unbounded line per batch.
                ringFullDrops++;
                long now = System.nanoTime();
                if (now - lastRingFullLog > 5_000_000_000L) {
                    lastRingFullLog = now;
                    RustVulkanMod.LOGGER.error(
                            "native feed ring full ({} ring bytes for {} committed, {} free): dropped {} batches",
                            needed, length, free, ringFullDrops);
                    ringFullDrops = 0;
                }
                // A consumer that isn't draining (stalled or failed) would otherwise
                // trigger a full resync on every batch: one recovery per 2 s at most.
                if (!recovering && now - lastFullRecovery > 2_000_000_000L) {
                    lastFullRecovery = now;
                    rescueKind = 2;
                }
                return;
            }
            if (FEED_CAP - startAt >= length) {
                // The whole batch fits before the ring wraps (the usual case): one bulk copy.
                MemorySegment.copy(records, 0, feed, FEED_DATA + startAt, length);
                writeCursor = w + length;
                FEED_WRITE.setRelease(feed, writeCursor);
                return;
            }
            long src = 0;
            while (src < length) {
                long record = 8 + Integer.toUnsignedLong(records.get(I32, src + 4));
                long at = w % FEED_CAP;
                long contig = FEED_CAP - at;
                if (contig < record) {
                    if (contig >= 8) {
                        feed.set(I32, FEED_DATA + at, 0);
                        feed.set(I32, FEED_DATA + at + 4, (int) (contig - 8));
                    }
                    w += contig;
                    at = 0;
                }
                MemorySegment.copy(records, src, feed, FEED_DATA + at, record);
                w += record;
                src += record;
            }
            writeCursor = w;
            FEED_WRITE.setRelease(feed, w);
        } catch (Throwable t) {
            ready = false;
            RustVulkanMod.LOGGER.error("feed write failed; native renderer stopped", t);
        }
    }

    /**
     * Rust-side drop counters, polled once per batch hand-off. {@code corrupt} means
     * stream framing broke (the mirror may be inconsistent — full resend, like a world
     * reset); {@code invalid} means records framed fine but were rejected — dedup caches
     * clear so state-bearing records re-emit on next use. Reactions coalesce to once a
     * second so a record that always fails can't resend-storm.
     */
    private static void pollRescue() {
        long corrupt = (long) FEED_CORRUPT.getVolatile(feed);
        long invalid = (long) FEED_INVALID.getVolatile(feed);
        if (corrupt == seenCorrupt && invalid == seenInvalid) {
            return;
        }
        boolean framing = corrupt != seenCorrupt;
        seenCorrupt = corrupt;
        seenInvalid = invalid;
        long now = System.nanoTime();
        if (now - lastRescue < 1_000_000_000L) {
            return;
        }
        lastRescue = now;
        rescueKind = Math.max(rescueKind, framing ? 2 : 1);
    }

    /**
     * Runs a queued {@link #rescueKind} recovery, if any — invoked by {@link
     * FeedBuffer#flush()} once the staging buffer is clean (position reset), so the
     * reset/resend records recovery emits append normally and may flush in turn.
     * No-op while another recovery is in flight or the renderer is down.
     */
    static void drainRescue() {
        if (recovering) {
            return;
        }
        if (!ready) {
            // feed is unmapped before start and dead after failure — pollRescue
            // would dereference the null segment; drop any queued request.
            rescueKind = 0;
            return;
        }
        pollRescue();
        int kind = rescueKind;
        rescueKind = 0;
        if (kind == 0) {
            return;
        }
        recovering = true;
        try {
            RustVulkanMod.feedRecovery(kind == 2);
        } finally {
            recovering = false;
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
