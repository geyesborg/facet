package com.rustvulkan;

import com.cleanroommc.client.sdl.Compositor;
import com.cleanroommc.client.sdl.NativeWindow;
import com.cleanroommc.client.sdl.Window;
import com.cleanroommc.lwjgly.spi.WindowBridge;
import com.rustvulkan.javagpu.GpuContext;
import com.rustvulkan.javagpu.GpuMeshCompute;
import com.rustvulkan.javagpu.GpuRingBuffer;
import com.rustvulkan.javagpu.GpuSurfaceFrame;
import com.rustvulkan.javagpu.ItemPipeline;
import com.rustvulkan.javagpu.JavaTextures;
import com.rustvulkan.javagpu.RectPipeline;
import com.rustvulkan.javagpu.TextPipeline;
import com.rustvulkan.javagpu.TexturedRectPipeline;
import com.rustvulkan.javagpu.Wgpu;
import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUBindGroupDescriptor;
import com.rustvulkan.wgpu.WGPUBindGroupEntry;
import com.rustvulkan.wgpu.WGPUBindGroupLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry;
import com.rustvulkan.wgpu.WGPUBlendComponent;
import com.rustvulkan.wgpu.WGPUBlendState;
import com.rustvulkan.wgpu.WGPUBufferDescriptor;
import com.rustvulkan.wgpu.WGPUChainedStruct;
import com.rustvulkan.wgpu.WGPUColor;
import com.rustvulkan.wgpu.WGPUColorTargetState;
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUFragmentState;
import com.rustvulkan.wgpu.WGPUMultisampleState;
import com.rustvulkan.wgpu.WGPUOrigin3D;
import com.rustvulkan.wgpu.WGPUPipelineLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUPrimitiveState;
import com.rustvulkan.wgpu.WGPURenderPassColorAttachment;
import com.rustvulkan.wgpu.WGPURenderPassDescriptor;
import com.rustvulkan.wgpu.WGPURenderPipelineDescriptor;
import com.rustvulkan.wgpu.WGPUSamplerDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferLayout;
import com.rustvulkan.wgpu.WGPUTexelCopyTextureInfo;
import com.rustvulkan.wgpu.WGPUTextureDescriptor;
import com.rustvulkan.wgpu.WGPUVertexAttribute;
import com.rustvulkan.wgpu.WGPUVertexBufferLayout;
import com.rustvulkan.wgpu.WGPUVertexState;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * Minimal Java-owned wgpu-native proof of concept. It is deliberately gated:
 * enabling it replaces only presentation with a clear pass while all window,
 * input and GL behavior continues to delegate to the SDL bridge.
 */
public final class JavaGpuProbe {
    private static final String ENABLE_PROPERTY = "rustvulkan.javagpu";
    private static final String LIB_PROPERTY = "rustvulkan.wgpuLib";
    private static final int WGPU_DEPTH_SLICE_UNDEFINED = -1;

    private final Window window;
    private final Arena arena = Arena.ofShared();
    private GpuContext gpu;
    private MemorySegment surface = MemorySegment.NULL;
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment queue = MemorySegment.NULL;
    private com.rustvulkan.javagpu.SkyPipeline skyPipeline;
    private com.rustvulkan.javagpu.CloudPipeline cloudPipeline;
    private MemorySegment depthTexture = MemorySegment.NULL;
    private MemorySegment depthView = MemorySegment.NULL;
    private TextPipeline textPipeline;
    private com.rustvulkan.javagpu.TerrainPipeline terrainPipeline;
    private RectPipeline rectPipeline;
    private TexturedRectPipeline texRectPipeline;
    private ItemPipeline itemPipeline;
    private com.rustvulkan.javagpu.MeshPipeline meshPipeline;
    private com.rustvulkan.javagpu.EntityPipeline entityPipeline;
    private com.rustvulkan.javagpu.SelectionPipeline selectionPipeline;
    private com.rustvulkan.javagpu.ParticlePipeline crackPipeline;
    private com.rustvulkan.javagpu.ParticlePipeline weatherPipeline;
    private com.rustvulkan.javagpu.ParticlePipeline particlePipeline;
    private com.rustvulkan.javagpu.MeshPipeline worldMeshPipeline;
    private com.rustvulkan.javagpu.PostPipeline postPipeline;
    private com.rustvulkan.javagpu.PanoramaPipeline panoramaPipeline;
    /** Last present of a frame no GUI scope drove (F1, no screen). */
    private long worldOnlyPresentNanos;
    private int format;
    private boolean failed;
    private boolean closed;
    private boolean loggedFirstFrame;
    private boolean loggedRenderState;
    private int lastAcquireStatus;
    private long frames;
    private long reconfigures;
    private long acquireFailures;
    private long skippedPresents;
    private long lastSummaryNanos;

    private int adapterRank;
    /** {@code -Drustvulkan.gpu.timeSubmit=true}: wait for each frame's GPU work
     * after submitting it (measurement only; it costs frame rate). */
    private static boolean timeSubmit;

    private JavaGpuProbe(Window window) {
        this.window = window;
    }

    /** The Java renderer is the default. {@code -Drustvulkan.javagpu=false},
     * or {@code javagpu=false} in {@code rustvulkan-dev.properties}, selects
     * the older Rust renderer instead (kept for comparison until it is
     * removed). The system property wins over the file. */
    public static boolean enabled() {
        String property = System.getProperty(ENABLE_PROPERTY);
        if (property != null) {
            return Boolean.parseBoolean(property);
        }
        File file = new File("rustvulkan-dev.properties");
        if (!file.isFile()) {
            return true;
        }
        Properties properties = new Properties();
        try (FileInputStream in = new FileInputStream(file)) {
            properties.load(in);
            return Boolean.parseBoolean(properties.getProperty("javagpu", "true"));
        } catch (IOException | IllegalArgumentException ignored) {
            return true;
        }
    }

    private static volatile boolean probeActive;
    private static volatile JavaGpuProbe activeProbe;

    /** The initialized probe, for the loading splash's frame renders. Null
     * until {@link #wrap} succeeds. */
    public static JavaGpuProbe activeProbe() {
        return activeProbe;
    }

    MemorySegment probeDevice() {
        return device;
    }

    MemorySegment probeQueue() {
        return queue;
    }

    MemorySegment probeSurface() {
        return surface;
    }

    int probeFormat() {
        return format;
    }

    MemorySegment probeDepthView() {
        return depthView;
    }

    Arena probeArena() {
        return arena;
    }

    int probePixelWidth() {
        return window.pixelWidth();
    }

    int probePixelHeight() {
        return window.pixelHeight();
    }

    /** The probe initialized and owns rendering — texture animation and the
     * other capture paths key off this (not {@link #enabled}, which is only
     * the user's opt-in and survives a failed initialization). */
    public static boolean active() {
        return probeActive;
    }

    /** Creates a delegating bridge whose swapBuffers renders the probe. Returns
     * null when the probe is unavailable, leaving the original bridge intact. */
    public static WindowBridge wrap(WindowBridge fallback, Window window) {
        if (!enabled() || fallback == null || window == null) {
            return null;
        }
        NativeWindow target = window.nativeWindow();
        if (target == null || target.compositor() != Compositor.WIN32) {
            // Not a failure: this renderer only knows Win32 surfaces so far.
            System.err.println("[rustvulkan] Java renderer not available on this window system ("
                    + (target == null ? "unknown" : target.compositor()) + "); using the Rust renderer");
            return null;
        }
        // Adapters are tried best first: the discrete GPU, an integrated one,
        // then a software (CPU) adapter. One that fails to bring the renderer
        // up is logged with its reason and the next is tried, so a bad driver
        // degrades to a slower adapter and never to a different renderer. Only
        // when every adapter has failed does the game stop, with every reason
        // in the crash report: a silent step aside would hide the bug.
        // gpuAdapter=integrated|cpu|discrete|<name part> in the dev properties
        // pins the adapter like -Drustvulkan.gpu.adapter does (testing an
        // integrated GPU or the software adapter on a machine with both).
        {
            File dev = new File("rustvulkan-dev.properties");
            if (dev.isFile()) {
                Properties properties = new Properties();
                try (FileInputStream in = new FileInputStream(dev)) {
                    properties.load(in);
                    String pinned = properties.getProperty("gpuAdapter");
                    if (pinned != null && !pinned.trim().isEmpty()
                            && System.getProperty("rustvulkan.gpu.adapter") == null) {
                        System.setProperty("rustvulkan.gpu.adapter", pinned.trim());
                    }
                    // gpu.<name>=value lines become -Drustvulkan.gpu.<name>
                    // (present mode, timing switches) for a test run.
                    for (String key : properties.stringPropertyNames()) {
                        if (key.startsWith("gpu.") && System.getProperty("rustvulkan." + key) == null) {
                            System.setProperty("rustvulkan." + key, properties.getProperty(key).trim());
                        }
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                    // no pin
                }
            }
        }
        timeSubmit = Boolean.getBoolean("rustvulkan.gpu.timeSubmit");
        GpuSkip.enabled = timeSubmit;
        JavaGpuProbe started = null;
        StringBuilder failures = new StringBuilder();
        Throwable last = null;
        for (int rank = 0; ; rank++) {
            JavaGpuProbe attempt = new JavaGpuProbe(window);
            attempt.adapterRank = rank;
            try {
                attempt.initialize();
                started = attempt;
                break;
            } catch (com.rustvulkan.javagpu.GpuContext.NoAdapterException none) {
                attempt.close();
                if (last == null) {
                    last = none;
                    failures.append(none.getMessage());
                }
                break;
            } catch (Throwable t) {
                String name = attempt.gpu == null ? "adapter " + (rank + 1) : attempt.gpu.adapterName();
                attempt.close();
                last = t;
                failures.append(failures.length() == 0 ? "" : "; ").append(name).append(": ").append(t);
                System.err.println("[rustvulkan] renderer failed to start on " + name + ": " + t
                        + " - trying the next adapter");
                t.printStackTrace();
            }
        }
        if (started == null) {
            throw new IllegalStateException("Rust Vulkan: the renderer could not start on any graphics adapter ("
                    + failures + "). To play without it, create an empty file named rustvulkan-disable in the"
                    + " game folder.", last);
        }
        JavaGpuProbe probe = started;
        if (failures.length() > 0) {
            System.err.println("[rustvulkan] renderer running on a fallback adapter: " + probe.gpu.adapterName()
                    + " (earlier failures: " + failures + ")");
        }
        probeActive = true;
        activeProbe = probe;
        Runtime.getRuntime().addShutdownHook(new Thread(probe::close, "rustvulkan-javagpu-shutdown"));
        System.err.println("[rustvulkan] Java wgpu probe active on SDL window");
        return (WindowBridge) Proxy.newProxyInstance(WindowBridge.class.getClassLoader(),
                new Class<?>[] { WindowBridge.class }, (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("swapBuffers") && method.getParameterCount() == 0) {
                        probe.render();
                        return null;
                    }
                    if (GlStub.active()) {
                        if (name.equals("adoptContext") && method.getParameterCount() == 1) {
                            GlStub.makeCurrent();
                            return WindowBridge.ContextResult.accepted(fallback.handle(), 1L);
                        }
                        if (name.equals("makeCurrent") && method.getParameterCount() == 0) {
                            GlStub.makeCurrent();
                            return null;
                        }
                        if (name.equals("releaseContext") && method.getParameterCount() == 0) {
                            GlStub.release();
                            return null;
                        }
                        if (name.equals("createSharedContext") && method.getParameterCount() == 0) {
                            return GlStub.sharedContext();
                        }
                    }
                    try {
                        return method.invoke(fallback, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private void initialize() throws IOException, InterruptedException {
        NativeWindow nativeWindow = window.nativeWindow();
        if (nativeWindow == null || nativeWindow.compositor() != Compositor.WIN32 || nativeWindow.handle() == 0) {
            throw new IllegalStateException("unsupported or unknown native window " + nativeWindow);
        }

        gpu = GpuContext.create(nativeWindow.handle(), System.getProperty(LIB_PROPERTY), adapterRank);
        surface = gpu.surface();
        device = gpu.device();
        queue = gpu.queue();
        format = gpu.format();
        textPipeline = new TextPipeline(device, queue, arena, format);
        terrainPipeline = new com.rustvulkan.javagpu.TerrainPipeline(device, queue, arena, format,
                gpu.capabilities());
        JavaTerrain.attach(terrainPipeline);
        skyPipeline = new com.rustvulkan.javagpu.SkyPipeline(device, queue, arena, format);
        JavaTerrain.attachSky(skyPipeline);
        cloudPipeline = new com.rustvulkan.javagpu.CloudPipeline(device, queue, arena, format);
        JavaTerrain.attachClouds(cloudPipeline);
        rectPipeline = new RectPipeline(device, queue, arena, format);
        texRectPipeline = new TexturedRectPipeline(device, queue, arena, format);
        itemPipeline = new ItemPipeline(device, queue, arena, format);
        meshPipeline = new com.rustvulkan.javagpu.MeshPipeline(device, queue, arena, format);
        entityPipeline = new com.rustvulkan.javagpu.EntityPipeline(device, queue, arena, format);
        JavaEntities.attach(entityPipeline);
        particlePipeline = new com.rustvulkan.javagpu.ParticlePipeline(device, queue, arena, format);
        JavaParticles.attach(particlePipeline);
        com.rustvulkan.JavaLeashes.attach(particlePipeline);
        com.rustvulkan.JavaNameplates.attach(particlePipeline);
        if (GpuMeshCompute.validationEnabled() || GpuMeshCompute.useEnabled()) {
            GpuMeshCompute.attach(gpu.instance(), device, queue, arena);
        }
        JavaTextures.attach(device, queue, arena, texRectPipeline);
        JavaTextures.attachItems(itemPipeline);
        JavaTextures.attachMeshes(meshPipeline);
        JavaTextures.attachTerrain(terrainPipeline);
        JavaTextures.attachSky(skyPipeline);
        JavaTextures.attachClouds(cloudPipeline);
        JavaTextures.attachEntities(entityPipeline);
        JavaTextures.attachParticles(particlePipeline);
        selectionPipeline = new com.rustvulkan.javagpu.SelectionPipeline(device, queue, arena, format);
        JavaSelection.attach(selectionPipeline);
        crackPipeline = new com.rustvulkan.javagpu.ParticlePipeline(device, queue, arena, format, true);
        com.rustvulkan.JavaDamage.attach(crackPipeline);
        JavaTextures.attachParticles(crackPipeline);
        weatherPipeline = new com.rustvulkan.javagpu.ParticlePipeline(device, queue, arena, format, false, true);
        com.rustvulkan.JavaWeather.attach(weatherPipeline);
        JavaTextures.attachParticles(weatherPipeline);
        JavaText.attach(textPipeline, rectPipeline, texRectPipeline, itemPipeline, meshPipeline);
        worldMeshPipeline = new com.rustvulkan.javagpu.MeshPipeline(device, queue, arena, format);
        JavaWorldMesh.attach(worldMeshPipeline);
        JavaTextures.attachWorldMeshes(worldMeshPipeline);
        // Pipeline variants earlier sessions compiled on first use are
        // compiled now, while the game is still loading.
        long warmBegan = System.nanoTime();
        itemPipeline.warm();
        meshPipeline.warm();
        worldMeshPipeline.warm();
        entityPipeline.warm();
        int warmed = com.rustvulkan.javagpu.Warmup.coldPipelines;
        if (warmed > 0) {
            System.err.println("[rustvulkan] warm-up: " + warmed + " pipeline variants in "
                    + (System.nanoTime() - warmBegan) / 1_000_000 + " ms");
        }
        com.rustvulkan.javagpu.Warmup.coldPipelines = 0;
        com.rustvulkan.javagpu.Warmup.coldPipelineNanos = 0;
        postPipeline = new com.rustvulkan.javagpu.PostPipeline(device, queue, format);
        panoramaPipeline = new com.rustvulkan.javagpu.PanoramaPipeline(device, queue, format);
        JavaPanorama.attach(panoramaPipeline);
    }

    /** The last presented frame as an RGB image (F2 screenshots), or null when
     * the probe has not rendered yet. Client thread. */
    public static java.awt.image.BufferedImage screenshot() {
        JavaGpuProbe probe = activeProbe;
        if (probe == null) {
            return null;
        }
        synchronized (probe) {
            if (probe.failed || probe.postPipeline == null) {
                return null;
            }
            try {
                int[] size = new int[2];
                int[] pixels = probe.postPipeline.readScene(probe.gpu.instance(), size);
                if (pixels == null) {
                    return null;
                }
                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(size[0], size[1],
                        java.awt.image.BufferedImage.TYPE_INT_RGB);
                image.setRGB(0, 0, size[0], size[1], pixels, 0, size[0]);
                return image;
            } catch (Throwable t) {
                System.err.println("[rustvulkan] Java wgpu probe screenshot failed: " + t);
                return null;
            }
        }
    }

    /** Every frame-scoped batch is consumed, whether the frame was presented
     * or skipped: nothing recorded for this game frame may reach the next. */
    private void endFrame() {
        JavaText.frameRendered();
        textPipeline.beginFrame();
        rectPipeline.beginFrame();
        texRectPipeline.beginFrame();
        itemPipeline.beginFrame();
        meshPipeline.beginFrame();
        JavaTerrain.endFrame();
        JavaPanorama.endFrame();
    }


    private MemorySegment stringView(String value) {
        return Wgpu.stringView(arena, value);
    }

    /** The splash renders before the game loop's first frame, so it cannot
     * rely on {@link #render}'s configure-on-size-change: configure once and
     * on every size change here. Caller must hold this probe's monitor. */
    void ensureSurfaceConfigured(int width, int height) {
        if (!gpu.configured() || gpu.width() != width || gpu.height() != height) {
            configure(width, height);
        }
    }

    private void configure(int newWidth, int newHeight) {
        gpu.configure(newWidth, newHeight);
        meshPipeline.setSurfaceSize(newWidth, newHeight);
        worldMeshPipeline.setSurfaceSize(newWidth, newHeight);
        JavaTerrain.surface(newWidth, newHeight);
        postPipeline.resize(newWidth, newHeight);
        // The depth buffer tracks the surface size. Only item quads test and
        // write it today (3D item faces composite by depth like vanilla's);
        // every other pipeline is painter-ordered and ignores it.
        if (!depthView.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureViewRelease(depthView);
            depthView = MemorySegment.NULL;
        }
        if (!depthTexture.equals(MemorySegment.NULL)) {
            WebGPU.wgpuTextureDestroy(depthTexture);
            WebGPU.wgpuTextureRelease(depthTexture);
            depthTexture = MemorySegment.NULL;
        }
        if (newWidth > 0 && newHeight > 0) {
            // Built in a scratch arena: the probe arena only frees at shutdown
            // and a window drag reconfigures once per size step.
            depthTexture = com.rustvulkan.javagpu.GpuBuild.texture(device, newWidth, newHeight, 1,
                    WebGPU.WGPUTextureFormat_Depth32Float(), Wgpu.TEXTURE_USAGE_RENDER_ATTACHMENT, "depth texture");
            depthView = WebGPU.wgpuTextureCreateView(depthTexture, MemorySegment.NULL);
            require(depthView, "depth texture view");
        }
    }

    /** Renders one probe frame. Failures disable the probe rather than
     * risking an unbounded per-frame exception or log stream. */
    private synchronized void render() {
        if (failed) {
            return;
        }
        JavaPerf.frame();
        GpuSkip.poll();
        LoadWarmup.frame();
        long renderStart = System.nanoTime();
        if (GpuContext.deviceLost()) {
            failed = true;
            System.err.println("[rustvulkan] Java wgpu probe stopped: the GPU device was lost"
                    + " (driver reset or GPU removed); restart the game to render again");
            return;
        }
        try {
            int pixelWidth = Math.max(0, window.pixelWidth());
            int pixelHeight = Math.max(0, window.pixelHeight());
            if (!loggedRenderState) {
                loggedRenderState = true;
                System.err.println("[rustvulkan] Java wgpu probe first swap: size=" + pixelWidth + "x" + pixelHeight
                        + " minimized=" + window.minimized() + " hidden=" + window.hidden());
            }
            if (window.hidden()) {
                window.show();
                System.err.println("[rustvulkan] Java wgpu probe showed SDL window");
                return;
            }
            if (pixelWidth == 0 || pixelHeight == 0 || window.minimized()) {
                // The game keeps rendering while minimised (for hours): its
                // batches must still be dropped every frame, or they grow
                // until the window comes back.
                GuiCapture.consumeGuiRedrew();
                GuiCapture.consumeGuiScoped();
                endFrame();
                return;
            }
            boolean vsyncChanged = gpu.vsync(net.minecraft.client.Minecraft.getMinecraft().gameSettings.enableVsync);
            if (!gpu.configured() || vsyncChanged || pixelWidth != gpu.width() || pixelHeight != gpu.height()) {
                configure(pixelWidth, pixelHeight);
                reconfigures++;
            }

            // Only redraw frames carry complete content. Retained frames emit
            // nothing — but the first-person hand renders every frame in the
            // world phase, outside the retained overlay, so retained frames
            // still carry a handful of hand-only ops. Presenting those frames
            // shows the hand floating over clear blue with the whole HUD
            // missing: the fast blue flash. Presenting only redraw frames
            // keeps every presented frame a complete snapshot; the swapchain
            // holds the last one in between. A redraw with genuinely empty
            // content (F1-hidden HUD) still presents blank, which is correct.
            boolean redrew = GuiCapture.consumeGuiRedrew();
            boolean guiScoped = GuiCapture.consumeGuiScoped();
            if (!redrew && !guiScoped && JavaTerrain.frameOpen()) {
                // A world frame no HUD or screen scope touched (F1 hides the
                // HUD, no screen open): nothing is retained and nothing will
                // ever flag a redraw, so the window used to freeze on the last
                // HUD frame. These frames are complete by themselves; present
                // them at the same cap the retained GUI redraws at.
                long now = System.nanoTime();
                if (GuiCapture.frameDue() || now - worldOnlyPresentNanos >= GuiCapture.redrawIntervalNanos()) {
                    worldOnlyPresentNanos = now;
                    redrew = true;
                }
            }
            if (!redrew) {
                skippedPresents++;
                // Kept GUI segments still replay into the frame's op stream;
                // drop it like a presented frame, or it grows every skipped frame.
                endFrame();
                return;
            }

            if (timeSubmit) {
                // Diagnostic: the queue writes the game frame issued (texture
                // animation, terrain uploads) run at the next submit; an empty
                // submit plus a wait times them apart from the frame's draws.
                long flushStart = System.nanoTime();
                WebGPU.wgpuQueueSubmit(queue, 0, MemorySegment.NULL);
                WebGPU.wgpuDevicePoll(device, 1, MemorySegment.NULL);
                JavaPerf.phase(4, System.nanoTime() - flushStart);
            }
            long acquireStart = System.nanoTime();
            try (Arena frameArena = Arena.ofConfined();
                    GpuSurfaceFrame frame = GpuSurfaceFrame.acquire(surface, frameArena)) {
                long recordStart = System.nanoTime();
                JavaPerf.phase(0, recordStart - acquireStart);
                JavaPerf.surface(gpu.width(), gpu.height());
                int status = frame.status();
                if (!frame.usable()) {
                    if (lastAcquireStatus != status) {
                        lastAcquireStatus = status;
                        System.err.println("[rustvulkan] Java wgpu probe acquire status=" + status);
                    }
                    acquireFailures++;
                    if (frame.shouldReconfigure()) {
                        configure(pixelWidth, pixelHeight);
                        reconfigures++;
                    }
                    // Nothing was presented, but the frame is over all the same.
                    endFrame();
                    return;
                }
                require(frame.texture(), "surface texture");

                MemorySegment encoder = MemorySegment.NULL;
                MemorySegment pass = MemorySegment.NULL;
                MemorySegment commandBuffer = MemorySegment.NULL;
                int presentStatus;
                try {
                    encoder = WebGPU.wgpuDeviceCreateCommandEncoder(device, MemorySegment.NULL);
                    require(encoder, "command encoder");

                    // The menu panorama's offscreen passes come first: its
                    // result is sampled by the first draw of the main pass.
                    JavaPanorama.render(encoder);

                    // The frame renders into the renderer's own scene texture;
                    // the post pass below puts it on the surface. The scene
                    // keeps the last presented frame readable (screenshots).
                    MemorySegment attachment = frameArena.allocate(WGPURenderPassColorAttachment.layout()).fill((byte) 0);
                    WGPURenderPassColorAttachment.view(attachment, postPipeline.sceneView());
                    WGPURenderPassColorAttachment.depthSlice(attachment, WGPU_DEPTH_SLICE_UNDEFINED);
                    WGPURenderPassColorAttachment.loadOp(attachment, WebGPU.WGPULoadOp_Clear());
                    WGPURenderPassColorAttachment.storeOp(attachment, WebGPU.WGPUStoreOp_Store());
                    MemorySegment clear = WGPURenderPassColorAttachment.clearValue(attachment);
                    // Without a world the frame starts black, like vanilla's
                    // cleared framebuffer under a menu.
                    float[] sky = JavaTerrain.clearColor();
                    WGPUColor.r(clear, sky != null ? sky[0] : 0.0);
                    WGPUColor.g(clear, sky != null ? sky[1] : 0.0);
                    WGPUColor.b(clear, sky != null ? sky[2] : 0.0);
                    WGPUColor.a(clear, 1.0);
                    // Post effects belong to the world view (spectator mob
                    // vision); vanilla drops them with the world.
                    int postEffect = JavaTerrain.frameOpen() ? EntityCapture.postEffectId() : 0;

                    MemorySegment passDescriptor = frameArena.allocate(WGPURenderPassDescriptor.layout()).fill((byte) 0);
                    WGPURenderPassDescriptor.colorAttachmentCount(passDescriptor, 1);
                    WGPURenderPassDescriptor.colorAttachments(passDescriptor, attachment);
                    MemorySegment depthAttachment = MemorySegment.NULL;
                    if (!depthView.equals(MemorySegment.NULL) && !GpuSkip.is("depth")) {
                        depthAttachment = frameArena
                                .allocate(com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.layout()).fill((byte) 0);
                        com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.view(depthAttachment, depthView);
                        com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthLoadOp(depthAttachment,
                                WebGPU.WGPULoadOp_Clear());
                        com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthStoreOp(depthAttachment,
                                WebGPU.WGPUStoreOp_Store());
                        com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthClearValue(depthAttachment, 1.0F);
                        WGPURenderPassDescriptor.depthStencilAttachment(passDescriptor, depthAttachment);
                    }
                    pass = WebGPU.wgpuCommandEncoderBeginRenderPass(encoder, passDescriptor);
                    require(pass, "render pass");
                    // GUI text positions are in scaled GUI space, not physical
                    // pixels — the ortho viewport must match ScaledResolution.
                    net.minecraft.client.gui.ScaledResolution scaled = new net.minecraft.client.gui.ScaledResolution(
                            net.minecraft.client.Minecraft.getMinecraft());
                    // Emission-order replay: glyph and rect runs interleave the
                    // way the game emitted them (backgrounds under text, strike
                    // lines over their glyphs).
                    long textOffsets = textPipeline.upload(scaled.getScaledWidth(), scaled.getScaledHeight());
                    long rectOffsets = rectPipeline.upload(scaled.getScaledWidth(), scaled.getScaledHeight());
                    long texRectOffsets = texRectPipeline.upload(scaled.getScaledWidth(), scaled.getScaledHeight());
                    long[] itemOffsets = itemPipeline.upload(scaled.getScaledWidth(), scaled.getScaledHeight());
                    long[] meshOffsets = meshPipeline.upload(scaled.getScaledWidth(), scaled.getScaledHeight());
                    // World first: vanilla renders terrain before any GUI content.
                    JavaSelection.viewport(gpu.width(), gpu.height());
                    JavaPanorama.draw(pass);
                    JavaTerrain.draw(pass);
                    // First-person hand: after the world, depth cleared — wgpu
                    // has no mid-pass clear, so the pass restarts with colour
                    // loading and depth clearing, the same mechanism the op
                    // stream's own depth clears use.
                    if (JavaEntities.handActive() || JavaWorldMesh.has(JavaWorldMesh.HAND)) {
                        WebGPU.wgpuRenderPassEncoderEnd(pass);
                        WebGPU.wgpuRenderPassEncoderRelease(pass);
                        WGPURenderPassColorAttachment.loadOp(attachment, WebGPU.WGPULoadOp_Load());
                        if (!depthAttachment.equals(MemorySegment.NULL)) {
                            com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthLoadOp(
                                    depthAttachment, WebGPU.WGPULoadOp_Clear());
                            com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthClearValue(
                                    depthAttachment, 1.0F);
                        }
                        pass = WebGPU.wgpuCommandEncoderBeginRenderPass(encoder, passDescriptor);
                        JavaEntities.drawHand(pass,
                                com.rustvulkan.javagpu.JavaTextures.viewFor(JavaTerrain.lightKey()));
                        JavaWorldMesh.draw(pass, gpu.width(), gpu.height(), JavaWorldMesh.HAND);
                        // Later GUI depth clears must not resurrect the world's depth.
                        WGPURenderPassColorAttachment.loadOp(attachment, WebGPU.WGPULoadOp_Load());
                    }
                    // Glowing entities: their silhouettes go into the mask
                    // target, and the blurred mask is added onto the scene
                    // here, after the world and hand and before the GUI,
                    // where vanilla composites its outline framebuffer.
                    if (JavaEntities.outlineActive() && !depthAttachment.equals(MemorySegment.NULL)
                            && !postPipeline.maskView().equals(MemorySegment.NULL)) {
                        WebGPU.wgpuRenderPassEncoderEnd(pass);
                        WebGPU.wgpuRenderPassEncoderRelease(pass);
                        pass = MemorySegment.NULL;
                        MemorySegment maskAttachment = frameArena.allocate(WGPURenderPassColorAttachment.layout())
                                .fill((byte) 0);
                        WGPURenderPassColorAttachment.view(maskAttachment, postPipeline.maskView());
                        WGPURenderPassColorAttachment.depthSlice(maskAttachment, WGPU_DEPTH_SLICE_UNDEFINED);
                        WGPURenderPassColorAttachment.loadOp(maskAttachment, WebGPU.WGPULoadOp_Clear());
                        WGPURenderPassColorAttachment.storeOp(maskAttachment, WebGPU.WGPUStoreOp_Store());
                        // The entity pipelines are built for a pass with the
                        // depth attachment; the silhouettes never test it.
                        com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthLoadOp(
                                depthAttachment, WebGPU.WGPULoadOp_Load());
                        MemorySegment maskDescriptor = frameArena.allocate(WGPURenderPassDescriptor.layout())
                                .fill((byte) 0);
                        WGPURenderPassDescriptor.colorAttachmentCount(maskDescriptor, 1);
                        WGPURenderPassDescriptor.colorAttachments(maskDescriptor, maskAttachment);
                        WGPURenderPassDescriptor.depthStencilAttachment(maskDescriptor, depthAttachment);
                        pass = WebGPU.wgpuCommandEncoderBeginRenderPass(encoder, maskDescriptor);
                        require(pass, "outline mask pass");
                        JavaEntities.drawOutlines(pass,
                                com.rustvulkan.javagpu.JavaTextures.viewFor(JavaTerrain.lightKey()));
                        WebGPU.wgpuRenderPassEncoderEnd(pass);
                        WebGPU.wgpuRenderPassEncoderRelease(pass);
                        pass = MemorySegment.NULL;
                        postPipeline.outline(encoder);
                        WGPURenderPassColorAttachment.loadOp(attachment, WebGPU.WGPULoadOp_Load());
                        pass = WebGPU.wgpuCommandEncoderBeginRenderPass(encoder, passDescriptor);
                        require(pass, "render pass");
                    }
                    int opCount = JavaText.opCount();
                    for (int opIndex = GpuSkip.is("gui") ? opCount : 0; opIndex < opCount; opIndex++) {
                        int type = JavaText.opType(opIndex);
                        if (type == 0) {
                            textPipeline.draw(pass, textOffsets, JavaText.opStart(opIndex), JavaText.opLen(opIndex));
                        } else if (type == 2) {
                            MemorySegment view = JavaTextures.viewFor(JavaText.opTex(opIndex));
                            if (!view.equals(MemorySegment.NULL)) {
                                texRectPipeline.draw(pass, texRectOffsets,
                                        texRectPipeline.bindGroupFor(JavaText.opTex(opIndex), view),
                                        JavaText.opStart(opIndex), JavaText.opLen(opIndex));
                            }
                        } else if (type == 3) {
                            MemorySegment view = JavaTextures.viewFor(JavaText.opTex(opIndex));
                            if (!view.equals(MemorySegment.NULL)) {
                                itemPipeline.draw(pass, itemOffsets,
                                        itemPipeline.bindGroupFor(JavaText.opTex(opIndex), view,
                                                JavaTextures.samplerFlags(JavaText.opTex(opIndex))),
                                        JavaText.opStart(opIndex), JavaText.opLen(opIndex));
                            }
                        } else if (type == 4) {
                            int glTex1 = JavaText.opTex1(opIndex);
                            MemorySegment view = JavaTextures.viewFor(JavaText.opTex(opIndex));
                            MemorySegment view1 = glTex1 != 0 ? JavaTextures.viewFor(glTex1)
                                    : JavaTextures.viewFor(0);
                            if (!view.equals(MemorySegment.NULL) && !view1.equals(MemorySegment.NULL)) {
                                meshPipeline.draw(pass, meshOffsets,
                                        meshPipeline.bindGroupFor(JavaText.opTex(opIndex), glTex1, view, view1,
                                                com.rustvulkan.javagpu.JavaTextures.samplerFlags(JavaText.opTex(opIndex))),
                                        JavaText.opStart(opIndex), JavaText.opLen(opIndex));
                            } else {
                                missingTexRuns++;
                            }
                        } else if (type == 5) {
                            // Depth clear mid-frame: wgpu has no mid-pass
                            // clear, so the pass ends and restarts with color
                            // loading (content preserved) and depth clearing
                            // to the captured value. The op stream's emission
                            // order makes this exactly where GL cleared.
                            WebGPU.wgpuRenderPassEncoderEnd(pass);
                            WebGPU.wgpuRenderPassEncoderRelease(pass);
                            WGPURenderPassColorAttachment.loadOp(attachment, WebGPU.WGPULoadOp_Load());
                            if (!depthAttachment.equals(MemorySegment.NULL)) {
                                com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthLoadOp(
                                        depthAttachment, WebGPU.WGPULoadOp_Clear());
                                com.rustvulkan.wgpu.WGPURenderPassDepthStencilAttachment.depthClearValue(
                                        depthAttachment, Float.intBitsToFloat(JavaText.opTex(opIndex)));
                            }
                            pass = WebGPU.wgpuCommandEncoderBeginRenderPass(encoder, passDescriptor);
                        } else {
                            rectPipeline.draw(pass, rectOffsets, JavaText.opStart(opIndex), JavaText.opLen(opIndex));
                        }
                    }
                    WebGPU.wgpuRenderPassEncoderEnd(pass);
                    WebGPU.wgpuRenderPassEncoderRelease(pass);
                    pass = MemorySegment.NULL;

                    if (!GpuSkip.is("post")) {
                        postPipeline.present(encoder, frame.view(), postEffect);
                    }

                    commandBuffer = WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL);
                    require(commandBuffer, "command buffer");
                    MemorySegment commands = frameArena.allocate(WebGPU.C_POINTER);
                    commands.set(WebGPU.C_POINTER, 0, commandBuffer);
                    long submitStart = System.nanoTime();
                    JavaPerf.phase(1, submitStart - recordStart);
                    WebGPU.wgpuQueueSubmit(queue, 1, commands);
                    if (timeSubmit) {
                        // Diagnostic: block until the GPU has executed the
                        // frame, so its execution time shows up as "submit"
                        // instead of hiding in the next acquire.
                        WebGPU.wgpuDevicePoll(device, 1, MemorySegment.NULL);
                    }
                    long presentStart = System.nanoTime();
                    JavaPerf.phase(2, presentStart - submitStart);
                    presentStatus = frame.present();
                    JavaPerf.phase(3, System.nanoTime() - presentStart);
                } finally {
                    if (!pass.equals(MemorySegment.NULL)) {
                        WebGPU.wgpuRenderPassEncoderRelease(pass);
                    }
                    if (!commandBuffer.equals(MemorySegment.NULL)) {
                        WebGPU.wgpuCommandBufferRelease(commandBuffer);
                    }
                    if (!encoder.equals(MemorySegment.NULL)) {
                        WebGPU.wgpuCommandEncoderRelease(encoder);
                    }
                }

                if (presentStatus != WebGPU.WGPUStatus_Success()) {
                    throw new IllegalStateException("wgpuSurfacePresent status=" + presentStatus);
                }
                frames++;
                JavaPerf.presented(System.nanoTime() - renderStart);
                if (!loggedFirstFrame) {
                    loggedFirstFrame = true;
                    System.err.println("[rustvulkan] Java wgpu probe presented first clear frame");
                }
                logSummary();
                // The presented batch is consumed: reset for the next frame.
                // Hook-emitted glyphs accumulate during game rendering; the test
                // text rides the same path so both validate together.
                endFrame();
            }
            consecutiveFailures = 0;
        } catch (Throwable t) {
            // One bad frame (a mod's odd draw, a transient surface state) must
            // not blank the window for the rest of the session: drop the
            // frame's batches and try again next frame. Only a failure that
            // repeats every frame stops the renderer. Logging is bounded: the
            // first few stack traces, then one line when it gives up.
            consecutiveFailures++;
            renderFailures++;
            if (renderFailures <= 3) {
                System.err.println("[rustvulkan] Java wgpu probe frame failed (" + renderFailures + "): " + t);
                t.printStackTrace();
            }
            try {
                endFrame();
            } catch (Throwable ignored) {
                // the batches are reset again by the next frame
            }
            if (consecutiveFailures >= 120) {
                failed = true;
                System.err.println("[rustvulkan] Java wgpu probe disabled after " + consecutiveFailures
                        + " consecutive failed frames (" + renderFailures + " in total): " + t);
            }
        }
    }

    private int consecutiveFailures;
    private long renderFailures;
    private void logSummary() {
        long now = System.nanoTime();
        if (lastSummaryNanos == 0) {
            lastSummaryNanos = now;
            return;
        }
        if (now - lastSummaryNanos >= 5_000_000_000L) {
            lastSummaryNanos = now;
            System.err.println("[rustvulkan] Java wgpu probe frames=" + frames + " reconfigures=" + reconfigures
                    + " acquireFailures=" + acquireFailures + " skipped=" + skippedPresents
                    + " glyphs=" + JavaText.glyphsThisFrame()
                    + " ops=" + opDigest()
                    + " missingTex=" + missingTexRuns
                    + " wgpuErrors=" + GpuContext.errorCount()
                    + (renderFailures > 0 ? " frameFailures=" + renderFailures : "")
                    + " " + JavaWorldMesh.digest()
                    + " " + GuiCapture.imFloorDigest()
                    + " " + JavaEntities.digest() + " " + JavaParticles.digest());
            missingTexRuns = 0;
        }
    }

    /** Health counter: texture runs skipped at draw time because the capture
     * is missing — nonzero means content silently absent, worth surfacing in
     * the periodic summary permanently. */
    private int missingTexRuns;

    /** Compact op-stream digest for the summary: instance totals per type. */
    private String opDigest() {
        int glyphOps = 0, rectOps = 0, texOps = 0, texInstances = 0, itemOps = 0, itemInstances = 0;
        int ops = JavaText.opCount();
        for (int i = 0; i < ops; i++) {
            switch (JavaText.opType(i)) {
                case 0 -> glyphOps += JavaText.opLen(i);
                case 1 -> rectOps += JavaText.opLen(i);
                case 2 -> {
                    texOps++;
                    texInstances += JavaText.opLen(i);
                }
                case 3 -> {
                    itemOps++;
                    itemInstances += JavaText.opLen(i);
                }
                default -> {
                }
            }
        }
        return ops + " tex=" + texInstances + "/" + texOps + " items=" + itemInstances + "/" + itemOps
                + " rects=" + rectOps;
    }

    /** Releases native objects deterministically. Rendering is confined to the
     * client thread; shutdown synchronizes with any in-flight frame. */
    private synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        failed = true;
        try {
            if (!depthView.equals(MemorySegment.NULL)) {
                WebGPU.wgpuTextureViewRelease(depthView);
                depthView = MemorySegment.NULL;
            }
            if (!depthTexture.equals(MemorySegment.NULL)) {
                WebGPU.wgpuTextureDestroy(depthTexture);
                WebGPU.wgpuTextureRelease(depthTexture);
                depthTexture = MemorySegment.NULL;
            }
            JavaWorldMesh.detach();
            if (worldMeshPipeline != null) {
                worldMeshPipeline.close();
                worldMeshPipeline = null;
            }
            JavaPanorama.detach();
            if (panoramaPipeline != null) {
                panoramaPipeline.close();
                panoramaPipeline = null;
            }
            if (postPipeline != null) {
                postPipeline.close();
                postPipeline = null;
            }
            JavaTerrain.detach();
            if (terrainPipeline != null) {
                terrainPipeline.close();
                terrainPipeline = null;
            }
            if (selectionPipeline != null) {
                selectionPipeline.close();
                selectionPipeline = null;
            }
            if (weatherPipeline != null) {
                weatherPipeline.close();
                weatherPipeline = null;
            }
            if (crackPipeline != null) {
                crackPipeline.close();
                crackPipeline = null;
            }
            if (textPipeline != null) {
                JavaText.detach();
                textPipeline.close();
                textPipeline = null;
            }
            if (itemPipeline != null) {
                itemPipeline.close();
                itemPipeline = null;
            }
            if (meshPipeline != null) {
                meshPipeline.close();
                meshPipeline = null;
            }
            if (texRectPipeline != null) {
                JavaTextures.detach();
                texRectPipeline.close();
                texRectPipeline = null;
            }
            if (rectPipeline != null) {
                rectPipeline.close();
                rectPipeline = null;
            }
            if (gpu != null) {
                gpu.close();
                gpu = null;
                surface = MemorySegment.NULL;
                device = MemorySegment.NULL;
                queue = MemorySegment.NULL;
            }
        } catch (Throwable t) {
            System.err.println("[rustvulkan] Java wgpu probe shutdown failed: " + t);
        } finally {
            arena.close();
        }
    }

    private static void require(MemorySegment segment, String name) {
        if (segment == null || segment.equals(MemorySegment.NULL)) {
            throw new IllegalStateException(name + " returned null");
        }
    }

}
