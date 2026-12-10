/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUChainedStruct;
import com.rustvulkan.wgpu.WGPUDeviceDescriptor;
import com.rustvulkan.wgpu.WGPUInstanceDescriptor;
import com.rustvulkan.wgpu.WGPUInstanceExtras;
import com.rustvulkan.wgpu.WGPUAdapterInfo;
import com.rustvulkan.wgpu.WGPULimits;
import com.rustvulkan.wgpu.WGPURequestDeviceCallback;
import com.rustvulkan.wgpu.WGPURequestDeviceCallbackInfo;
import com.rustvulkan.wgpu.WGPUSurfaceCapabilities;
import com.rustvulkan.wgpu.WGPUSurfaceConfiguration;
import com.rustvulkan.wgpu.WGPUSurfaceDescriptor;
import com.rustvulkan.wgpu.WGPUSurfaceSourceWindowsHWND;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Root Java-owned wgpu-native context: library, instance, Win32 surface, adapter,
 * device, queue and surface configuration. Objects created from the device are
 * owned by their callers and must be released before {@link #close()}.
 */
public final class GpuContext implements AutoCloseable {
    private final Arena arena = Arena.ofShared();
    private MemorySegment instance = MemorySegment.NULL;
    private MemorySegment surface = MemorySegment.NULL;
    private MemorySegment adapter = MemorySegment.NULL;
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment queue = MemorySegment.NULL;
    private int format;
    private int alphaMode;
    private int presentMode;
    private int width;
    private int height;
    private boolean configured;
    private boolean closed;
    private GpuCapabilities capabilities;

    private GpuContext() {
    }

    /** {@code rank} 0 is the best adapter that can present to the window, 1
     * the next best, and so on; {@link NoAdapterException} past the last. */
    public static GpuContext create(long hwnd, String libraryOverride, int rank)
            throws IOException, InterruptedException {
        GpuContext context = new GpuContext();
        context.rank = rank;
        try {
            context.initialize(hwnd, libraryOverride);
            return context;
        } catch (Throwable t) {
            // Cleanup after a partial start may itself fail; keep the original cause.
            try {
                context.close();
            } catch (Throwable cleanup) {
                t.addSuppressed(cleanup);
            }
            throw t;
        }
    }

    private void initialize(long hwnd, String libraryOverride) throws IOException, InterruptedException {
        Wgpu.loadLibrary(libraryOverride);
        installLog();
        // One all-backend instance and surface (creating a surface on a backend
        // that can't present to this window panics inside wgpu-native, so never
        // probe that way); adapters are then requested per backend, best first,
        // each required to be compatible with the surface: Vulkan, DX12, any.
        // -Drustvulkan.gpu.backend=vulkan|dx12|auto pins one.
        createInstanceAndSurface(hwnd, 0);
        adapter = chooseAdapter();
        requestDevice();
        // Info during setup (adapter/surface reasons), warnings only afterwards.
        WebGPU.wgpuSetLogLevel(WebGPU.WGPULogLevel_Warn());
        queue = Wgpu.require(WebGPU.wgpuDeviceGetQueue(device), "wgpuDeviceGetQueue");
        querySurfaceCapabilities();
    }

    /** {@code GetModuleHandleW(NULL)}: the HINSTANCE of the executable. */
    private static MemorySegment processModule() {
        try {
            java.lang.foreign.Linker linker = java.lang.foreign.Linker.nativeLinker();
            java.lang.foreign.SymbolLookup kernel32 = java.lang.foreign.SymbolLookup.libraryLookup("kernel32",
                    Arena.global());
            java.lang.invoke.MethodHandle getModuleHandle = linker.downcallHandle(
                    kernel32.find("GetModuleHandleW").orElseThrow(),
                    java.lang.foreign.FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            return (MemorySegment) getModuleHandle.invokeExact(MemorySegment.NULL);
        } catch (Throwable t) {
            System.err.println("[rustvulkan] GetModuleHandleW failed; Vulkan surfaces unavailable: " + t);
            return MemorySegment.NULL;
        }
    }

    /** Enumerates every adapter, keeps those whose surface capabilities for this
     * window are non-empty (the one reliable compatibility test: a surface that
     * a backend can't present to reports no formats), and picks the best by
     * backend and type: Vulkan before DX12 before others, discrete before
     * integrated before software. -Drustvulkan.gpu.backend=vulkan|dx12 restricts
     * the choice; every candidate is logged with its verdict. */
    private MemorySegment chooseAdapter() {
        String pin = System.getProperty("rustvulkan.gpu.backend", "auto").toLowerCase(java.util.Locale.ROOT);
        long count = WebGPU.wgpuInstanceEnumerateAdapters(instance, MemorySegment.NULL, MemorySegment.NULL);
        MemorySegment list = arena.allocate(ValueLayout.ADDRESS, Math.max(1, count));
        count = WebGPU.wgpuInstanceEnumerateAdapters(instance, MemorySegment.NULL, list);
        String want = System.getProperty("rustvulkan.gpu.adapter", "").toLowerCase(java.util.Locale.ROOT);
        java.util.List<MemorySegment> handles = new java.util.ArrayList<>();
        java.util.List<Integer> scores = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        for (long i = 0; i < count; i++) {
            MemorySegment candidate = list.getAtIndex(ValueLayout.ADDRESS, i);
            MemorySegment info = arena.allocate(WGPUAdapterInfo.layout()).fill((byte) 0);
            WebGPU.wgpuAdapterGetInfo(candidate, info);
            int backend = WGPUAdapterInfo.backendType(info);
            int type = WGPUAdapterInfo.adapterType(info);
            String name = Wgpu.stringView(WGPUAdapterInfo.device(info));
            WebGPU.wgpuAdapterInfoFreeMembers(info);
            MemorySegment caps = arena.allocate(WGPUSurfaceCapabilities.layout()).fill((byte) 0);
            int status = WebGPU.wgpuSurfaceGetCapabilities(surface, candidate, caps);
            long formats = status == WebGPU.WGPUStatus_Success() ? WGPUSurfaceCapabilities.formatCount(caps) : 0;
            WebGPU.wgpuSurfaceCapabilitiesFreeMembers(caps);
            boolean vulkan = backend == WebGPU.WGPUBackendType_Vulkan();
            boolean dx12 = backend == WebGPU.WGPUBackendType_D3D12();
            boolean discrete = type == WebGPU.WGPUAdapterType_DiscreteGPU();
            boolean integrated = type == WebGPU.WGPUAdapterType_IntegratedGPU();
            String kind = discrete ? "discrete" : integrated ? "integrated"
                    : type == WebGPU.WGPUAdapterType_CPU() ? "cpu" : "other";
            boolean allowed = switch (pin) {
                case "vulkan" -> vulkan;
                case "dx12", "d3d12" -> dx12;
                default -> true;
            } && (want.isEmpty() || want.equals(kind) || name.toLowerCase(java.util.Locale.ROOT).contains(want));
            // Best first: a discrete GPU, then an integrated one, then anything
            // else, then a software (CPU) adapter; Vulkan before DX12 within
            // each. Every one that can present is a candidate, so a failure on
            // one falls through to the next, down to the CPU.
            int score = formats == 0 || !allowed ? -1
                    : (vulkan ? 20 : dx12 ? 10 : 0)
                            + (discrete ? 300 : integrated ? 200 : kind.equals("cpu") ? 0 : 100);
            System.err.println("[rustvulkan] wgpu adapter " + name + " (" + kind + ") backend=" + backend
                    + " surfaceFormats=" + formats + (allowed ? "" : " (excluded by rustvulkan.gpu.backend/adapter)")
                    + " score=" + score);
            if (score < 0) {
                WebGPU.wgpuAdapterRelease(candidate);
                continue;
            }
            int at = 0;
            while (at < scores.size() && scores.get(at) >= score) {
                at++;
            }
            handles.add(at, candidate);
            scores.add(at, score);
            names.add(at, name + " (" + kind + (vulkan ? ", Vulkan" : dx12 ? ", DX12" : "") + ")");
        }
        MemorySegment chosen = MemorySegment.NULL;
        for (int i = 0; i < handles.size(); i++) {
            if (i == rank) {
                chosen = handles.get(i);
                adapterName = names.get(i);
            } else {
                WebGPU.wgpuAdapterRelease(handles.get(i));
            }
        }
        if (chosen.equals(MemorySegment.NULL)) {
            throw new NoAdapterException(handles.isEmpty()
                    ? "no wgpu adapter can present to this window (backend=" + pin + ", adapter=" + want + ")"
                    : "no further adapter to try (" + handles.size() + " tried)");
        }
        System.err.println("[rustvulkan] using adapter " + (rank + 1) + " of " + handles.size() + ": " + adapterName);
        return chosen;
    }

    /** There is no adapter at the requested rank: the fallback chain ended. */
    public static final class NoAdapterException extends IllegalStateException {
        NoAdapterException(String message) {
            super(message);
        }
    }

    private int rank;
    private String adapterName = "";

    /** The chosen adapter, for messages. */
    public String adapterName() {
        return adapterName;
    }

    /** wgpu-native's own log (warnings and errors), bounded: the first 200 lines,
     * then silence. Errors from adapter/device requests only say "Validation
     * Error" through the callback status; the reason is here. */
    private static final java.util.concurrent.atomic.AtomicInteger LOG_BUDGET =
            new java.util.concurrent.atomic.AtomicInteger(200);
    private static MemorySegment logCallback;

    private static synchronized void installLog() {
        if (logCallback != null) {
            return;
        }
        logCallback = com.rustvulkan.wgpu.WGPULogCallback.allocate((level, message, userdata) -> {
            if (LOG_BUDGET.getAndDecrement() > 0) {
                System.err.println("[wgpu-native] level=" + level + " " + Wgpu.stringView(message));
            }
        }, Arena.global());
        WebGPU.wgpuSetLogCallback(logCallback, MemorySegment.NULL);
        WebGPU.wgpuSetLogLevel(WebGPU.WGPULogLevel_Info());
    }

    // wgpu-native's default handlers for uncaptured errors and device loss
    // panic, and a Rust panic across FFI aborts the JVM: every validation
    // mistake (a bad descriptor, a shader that fails to parse) used to kill the
    // game. With handlers installed the failing object is merely invalid, the
    // reason is logged (bounded) and the game keeps running. The stubs live in
    // the global arena: wgpu may call them while the device is being released.
    private static final java.util.concurrent.atomic.AtomicInteger ERROR_BUDGET =
            new java.util.concurrent.atomic.AtomicInteger(40);
    private static final java.util.concurrent.atomic.AtomicLong ERRORS = new java.util.concurrent.atomic.AtomicLong();
    private static volatile boolean deviceLost;
    private static volatile boolean closing;
    private static MemorySegment errorCallback;
    private static MemorySegment lostCallback;

    /** Uncaptured wgpu errors since startup (validation, out-of-memory, internal). */
    public static long errorCount() {
        return ERRORS.get();
    }

    /** The device was lost (driver reset, GPU removed); nothing can render until restart. */
    public static boolean deviceLost() {
        return deviceLost;
    }

    private static synchronized void installErrorCallbacks(MemorySegment descriptor) {
        if (errorCallback == null) {
            errorCallback = com.rustvulkan.wgpu.WGPUUncapturedErrorCallback.allocate(
                    (device, type, message, userdata1, userdata2) -> {
                        // Never let a Java exception escape an upcall: that also aborts the JVM.
                        try {
                            long count = ERRORS.incrementAndGet();
                            int left = ERROR_BUDGET.getAndDecrement();
                            if (left > 0) {
                                System.err.println("[rustvulkan] wgpu error #" + count + " type=" + type + ": "
                                        + Wgpu.stringView(message));
                                if (count <= 2) {
                                    // wgpu reports the error from inside the failing
                                    // call: the Java stack says which call that was.
                                    new Throwable("wgpu error #" + count + " raised here").printStackTrace();
                                }
                                if (left == 1) {
                                    System.err.println("[rustvulkan] further wgpu errors are only counted"
                                            + " (wgpuErrors= in the probe summary)");
                                }
                            }
                        } catch (Throwable ignored) {
                            // logging is best-effort
                        }
                    }, Arena.global());
            lostCallback = com.rustvulkan.wgpu.WGPUDeviceLostCallback.allocate(
                    (device, reason, message, userdata1, userdata2) -> {
                        try {
                            if (closing || reason == WebGPU.WGPUDeviceLostReason_Destroyed()) {
                                return;
                            }
                            deviceLost = true;
                            System.err.println("[rustvulkan] wgpu device lost reason=" + reason + ": "
                                    + Wgpu.stringView(message));
                        } catch (Throwable ignored) {
                            // logging is best-effort
                        }
                    }, Arena.global());
        }
        com.rustvulkan.wgpu.WGPUUncapturedErrorCallbackInfo.callback(
                WGPUDeviceDescriptor.uncapturedErrorCallbackInfo(descriptor), errorCallback);
        MemorySegment lost = WGPUDeviceDescriptor.deviceLostCallbackInfo(descriptor);
        com.rustvulkan.wgpu.WGPUDeviceLostCallbackInfo.mode(lost, WebGPU.WGPUCallbackMode_AllowSpontaneous());
        com.rustvulkan.wgpu.WGPUDeviceLostCallbackInfo.callback(lost, lostCallback);
    }

    private void createInstanceAndSurface(long hwnd, long backends) {
        MemorySegment extras = arena.allocate(WGPUInstanceExtras.layout()).fill((byte) 0);
        WGPUChainedStruct.sType(WGPUInstanceExtras.chain(extras), WebGPU.WGPUSType_InstanceExtras());
        WGPUInstanceExtras.backends(extras, backends);
        MemorySegment instanceDescriptor = arena.allocate(WGPUInstanceDescriptor.layout()).fill((byte) 0);
        WGPUInstanceDescriptor.nextInChain(instanceDescriptor, extras);
        instance = Wgpu.require(WebGPU.wgpuCreateInstance(instanceDescriptor), "wgpuCreateInstance");

        MemorySegment hwndSource = arena.allocate(WGPUSurfaceSourceWindowsHWND.layout()).fill((byte) 0);
        MemorySegment chain = WGPUSurfaceSourceWindowsHWND.chain(hwndSource);
        WGPUChainedStruct.sType(chain, WebGPU.WGPUSType_SurfaceSourceWindowsHWND());
        // Vulkan's vkCreateWin32SurfaceKHR requires the window's HINSTANCE (DX12
        // ignores it): with NULL the Vulkan surface silently fails and only DX12
        // can present. SDL registers its window class on the process module.
        WGPUSurfaceSourceWindowsHWND.hinstance(hwndSource, processModule());
        WGPUSurfaceSourceWindowsHWND.hwnd(hwndSource, MemorySegment.ofAddress(hwnd));

        MemorySegment surfaceDescriptor = arena.allocate(WGPUSurfaceDescriptor.layout()).fill((byte) 0);
        WGPUSurfaceDescriptor.nextInChain(surfaceDescriptor, hwndSource);
        surface = Wgpu.require(WebGPU.wgpuInstanceCreateSurface(instance, surfaceDescriptor), "wgpuInstanceCreateSurface");
    }

    private void requestDevice() throws InterruptedException {
        AtomicBoolean completed = new AtomicBoolean();
        AtomicReference<MemorySegment> result = new AtomicReference<>(MemorySegment.NULL);
        AtomicReference<String> error = new AtomicReference<>("");
        MemorySegment callback = WGPURequestDeviceCallback.allocate((status, value, message, userdata1, userdata2) -> {
            if (status == WebGPU.WGPURequestDeviceStatus_Success()) {
                // Upcall arguments may be scoped to the callback; keep only the
                // handle's address, not the callback's segment.
                result.set(MemorySegment.ofAddress(value.address()));
            } else {
                error.set(Wgpu.stringView(message));
            }
            completed.set(true);
        }, arena);
        MemorySegment callbackInfo = arena.allocate(WGPURequestDeviceCallbackInfo.layout()).fill((byte) 0);
        WGPURequestDeviceCallbackInfo.mode(callbackInfo, WebGPU.WGPUCallbackMode_AllowProcessEvents());
        WGPURequestDeviceCallbackInfo.callback(callbackInfo, callback);
        // Ask for everything the adapter offers (its own limits, the optional
        // features the renderer can use); GpuCapabilities decides what is on.
        MemorySegment limits = arena.allocate(WGPULimits.layout()).fill((byte) 0);
        WebGPU.wgpuAdapterGetLimits(adapter, limits);
        capabilities = GpuCapabilities.probe(adapter, limits, arena);
        System.err.println("[rustvulkan] " + capabilities.summary());
        MemorySegment descriptor = arena.allocate(WGPUDeviceDescriptor.layout()).fill((byte) 0);
        int[] features = capabilities.requiredFeatures;
        MemorySegment featureList = arena.allocate(ValueLayout.JAVA_INT, Math.max(1, features.length));
        for (int i = 0; i < features.length; i++) {
            featureList.setAtIndex(ValueLayout.JAVA_INT, i, features[i]);
        }
        WGPUDeviceDescriptor.requiredFeatureCount(descriptor, features.length);
        WGPUDeviceDescriptor.requiredFeatures(descriptor, featureList);
        WGPUDeviceDescriptor.requiredLimits(descriptor, limits);
        installErrorCallbacks(descriptor);
        WebGPU.wgpuAdapterRequestDevice(arena, adapter, descriptor, callbackInfo);
        pumpUntil(completed);
        device = result.get();
        if (device.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("wgpu device request failed: " + error.get());
        }
    }

    private void pumpUntil(AtomicBoolean completed) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!completed.get() && System.nanoTime() < deadline) {
            WebGPU.wgpuInstanceProcessEvents(instance);
            Thread.sleep(1);
        }
        if (!completed.get()) {
            throw new IllegalStateException("timed out waiting for a wgpu request callback");
        }
    }

    private void querySurfaceCapabilities() {
        MemorySegment capabilities = arena.allocate(WGPUSurfaceCapabilities.layout()).fill((byte) 0);
        WebGPU.wgpuSurfaceGetCapabilities(surface, adapter, capabilities);
        long formatCount = WGPUSurfaceCapabilities.formatCount(capabilities);
        long alphaCount = WGPUSurfaceCapabilities.alphaModeCount(capabilities);
        long presentCount = WGPUSurfaceCapabilities.presentModeCount(capabilities);
        if (formatCount == 0 || alphaCount == 0 || presentCount == 0) {
            WebGPU.wgpuSurfaceCapabilitiesFreeMembers(capabilities);
            throw new IllegalStateException("incomplete surface capabilities formats=" + formatCount
                    + " alphaModes=" + alphaCount + " presentModes=" + presentCount);
        }
        MemorySegment formats = WGPUSurfaceCapabilities.formats(capabilities).reinterpret(formatCount * 4L);
        MemorySegment alphaModes = WGPUSurfaceCapabilities.alphaModes(capabilities).reinterpret(alphaCount * 4L);
        MemorySegment presentModes = WGPUSurfaceCapabilities.presentModes(capabilities).reinterpret(presentCount * 4L);
        // Vanilla's GL framebuffer stores shader output unchanged; an *Srgb
        // surface would gamma-encode every write and wash the image out. Prefer
        // the first non-sRGB format the surface offers.
        format = formats.get(ValueLayout.JAVA_INT, 0);
        for (long i = 0; i < formatCount; i++) {
            int candidate = formats.get(ValueLayout.JAVA_INT, i * 4L);
            if (candidate != WebGPU.WGPUTextureFormat_BGRA8UnormSrgb()
                    && candidate != WebGPU.WGPUTextureFormat_RGBA8UnormSrgb()) {
                format = candidate;
                break;
            }
        }
        System.err.println("[rustvulkan] surface format " + format + " (first offered "
                + formats.get(ValueLayout.JAVA_INT, 0) + ")");
        alphaMode = alphaModes.get(ValueLayout.JAVA_INT, 0);
        int first = presentModes.get(ValueLayout.JAVA_INT, 0);
        boolean hasFifo = false;
        boolean hasMailbox = false;
        boolean hasImmediate = false;
        for (long i = 0; i < presentCount; i++) {
            int mode = presentModes.get(ValueLayout.JAVA_INT, i * 4L);
            hasFifo |= mode == WebGPU.WGPUPresentMode_Fifo();
            hasMailbox |= mode == WebGPU.WGPUPresentMode_Mailbox();
            hasImmediate |= mode == WebGPU.WGPUPresentMode_Immediate();
        }
        vsyncMode = hasFifo ? WebGPU.WGPUPresentMode_Fifo() : first;
        // VSync off: a mode that never blocks the client thread in present.
        // Mailbox first (no tearing: the compositor takes the newest finished
        // frame), then Immediate, else the vsync mode.
        freeMode = hasMailbox ? WebGPU.WGPUPresentMode_Mailbox()
                : hasImmediate ? WebGPU.WGPUPresentMode_Immediate() : vsyncMode;
        // -Drustvulkan.gpu.present=immediate|mailbox|fifo picks the VSync-off
        // mode by hand (measurement; the default is mailbox, which cannot tear).
        String pinned = System.getProperty("rustvulkan.gpu.present", "").toLowerCase(java.util.Locale.ROOT);
        if (pinned.equals("immediate") && hasImmediate) {
            freeMode = WebGPU.WGPUPresentMode_Immediate();
        } else if (pinned.equals("mailbox") && hasMailbox) {
            freeMode = WebGPU.WGPUPresentMode_Mailbox();
        } else if (pinned.equals("fifo") && hasFifo) {
            freeMode = WebGPU.WGPUPresentMode_Fifo();
        }
        presentMode = vsyncMode;
        System.err.println("[rustvulkan] present modes: vsync=" + vsyncMode + " free=" + freeMode);
        WebGPU.wgpuSurfaceCapabilitiesFreeMembers(capabilities);
    }

    private int vsyncMode;
    private int freeMode;

    /** Follows the game's VSync option. Returns true when the present mode
     * changed: the caller must reconfigure the surface for it to apply. */
    public boolean vsync(boolean enabled) {
        int wanted = enabled ? vsyncMode : freeMode;
        if (wanted == presentMode) {
            return false;
        }
        presentMode = wanted;
        return true;
    }

    /** Reconfigures the surface. There must be no acquired surface texture alive:
     * wgpu-native panics fatally in that case rather than throwing a Java error. */
    public void configure(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0) {
            throw new IllegalArgumentException("surface size must be positive: " + newWidth + "x" + newHeight);
        }
        // Scratch, not the context arena: a window drag reconfigures per size
        // step, and the context arena only frees at shutdown.
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment config = scratch.allocate(WGPUSurfaceConfiguration.layout()).fill((byte) 0);
            WGPUSurfaceConfiguration.device(config, device);
            WGPUSurfaceConfiguration.format(config, format);
            WGPUSurfaceConfiguration.usage(config, Wgpu.TEXTURE_USAGE_RENDER_ATTACHMENT);
            WGPUSurfaceConfiguration.width(config, newWidth);
            WGPUSurfaceConfiguration.height(config, newHeight);
            WGPUSurfaceConfiguration.alphaMode(config, alphaMode);
            WGPUSurfaceConfiguration.presentMode(config, presentMode);
            // One queued frame instead of wgpu's default two: under FIFO each
            // extra queued frame is a whole refresh interval of input latency.
            MemorySegment extras = scratch.allocate(com.rustvulkan.wgpu.WGPUSurfaceConfigurationExtras.layout())
                    .fill((byte) 0);
            WGPUChainedStruct.sType(com.rustvulkan.wgpu.WGPUSurfaceConfigurationExtras.chain(extras),
                    WebGPU.WGPUSType_SurfaceConfigurationExtras());
            com.rustvulkan.wgpu.WGPUSurfaceConfigurationExtras.desiredMaximumFrameLatency(extras, 1);
            WGPUSurfaceConfiguration.nextInChain(config, extras);
            WebGPU.wgpuSurfaceConfigure(surface, config);
        }
        width = newWidth;
        height = newHeight;
        configured = true;
    }

    /** Hardware/driver capabilities and the renderer feature decisions. */
    public GpuCapabilities capabilities() {
        return capabilities;
    }

    public Arena arena() {
        return arena;
    }

    public MemorySegment instance() {
        return instance;
    }

    public MemorySegment surface() {
        return surface;
    }

    public MemorySegment adapter() {
        return adapter;
    }

    public MemorySegment device() {
        return device;
    }

    public MemorySegment queue() {
        return queue;
    }

    public int format() {
        return format;
    }

    public int alphaMode() {
        return alphaMode;
    }

    public int presentMode() {
        return presentMode;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public boolean configured() {
        return configured;
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        closing = true;
        try {
            if (!queue.equals(MemorySegment.NULL)) {
                WebGPU.wgpuQueueRelease(queue);
                queue = MemorySegment.NULL;
            }
            if (!surface.equals(MemorySegment.NULL)) {
                if (configured) {
                    WebGPU.wgpuSurfaceUnconfigure(surface);
                    configured = false;
                }
                WebGPU.wgpuSurfaceRelease(surface);
                surface = MemorySegment.NULL;
            }
            if (!device.equals(MemorySegment.NULL)) {
                WebGPU.wgpuDeviceRelease(device);
                device = MemorySegment.NULL;
            }
            if (!adapter.equals(MemorySegment.NULL)) {
                WebGPU.wgpuAdapterRelease(adapter);
                adapter = MemorySegment.NULL;
            }
            if (!instance.equals(MemorySegment.NULL)) {
                WebGPU.wgpuInstanceRelease(instance);
                instance = MemorySegment.NULL;
            }
        } finally {
            arena.close();
        }
    }
}
