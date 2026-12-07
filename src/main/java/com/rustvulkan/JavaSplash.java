package com.rustvulkan;

import com.rustvulkan.javagpu.GpuSurfaceFrame;
import com.rustvulkan.javagpu.RectPipeline;
import com.rustvulkan.wgpu.WGPUColor;
import com.rustvulkan.wgpu.WGPURenderPassColorAttachment;
import com.rustvulkan.wgpu.WGPURenderPassDescriptor;
import com.rustvulkan.wgpu.WebGPU;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.List;

/**
 * The loading splash in javagpu mode, drawn through the probe's own surface.
 * The native {@code loading.rs} screen renders into the winit window, which
 * javagpu mode keeps hidden — so during mod loading nothing presented at all
 * (Matthew's black screen). Forge's splash is stood down either way.
 *
 * Rendering happens synchronously inside the {@link LoadingScreen} bar hooks:
 * bars update on the loading thread while the game loop has not started, so a
 * frame rendered there neither needs a splash thread nor contends with real
 * frames — the boundary is covered by synchronizing on the probe instance
 * (the same monitor {@code JavaGpuProbe.render} uses) and by the
 * {@link LoadingScreen#splashActive()} gate.
 *
 * Layout mirrors {@code native/src/loading.rs}: a 640x480 virtual space
 * centred on the window at 1:1 pixels — memory bar near the top, progress
 * bars stacked at y=310+55i, the vanilla splash.properties colours. Text and
 * the rotating forge logo are a follow-up (phase 1 is bars and background).
 */
public final class JavaSplash {

    private static final int BAR_WIDTH = 400;
    private static final int BAR_HEIGHT = 20;
    private static final float TEXT_HEIGHT = 20.0F;
    private static final float BAR_OFFSET = 55.0F;
    private static final long FRAME_NANOS = 16_000_000L;

    // Vanilla splash.properties defaults (config-file parsing is a follow-up).
    private static final int BACKGROUND = 0xFFFFFF;
    private static final int BAR_BORDER = 0xC0C0C0;
    private static final int BAR = 0xCB3D35;
    private static final int BAR_BACKGROUND = 0xFFFFFF;
    private static final int MEMORY_GOOD = 0x78CB34;
    private static final int MEMORY_WARN = 0xE6E84A;
    private static final int MEMORY_LOW = 0xE42F2F;

    private static RectPipeline rects;
    private static long lastFrameNanos;
    private static boolean failed;
    private static boolean loggedFirst;

    private JavaSplash() {
    }

    /** Renders one splash frame when due. Called from the LoadingScreen bar
     * hooks and its daemon wake; throttled to one frame per 16 ms. */
    public static void renderFrame() {
        if (failed || !LoadingScreen.splashActive() || !JavaGpuProbe.active()) {
            return;
        }
        JavaGpuProbe probe = JavaGpuProbe.activeProbe();
        if (probe == null) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastFrameNanos < FRAME_NANOS) {
            return;
        }
        lastFrameNanos = now;
        synchronized (probe) {
            if (!LoadingScreen.splashActive()) {
                return;
            }
            try {
                render(probe);
            } catch (Throwable t) {
                failed = true;
                System.err.println("[rustvulkan] java splash disabled after render failure: " + t);
            }
        }
    }

    /** Drops the pipeline with the probe's device — the splash is transient. */
    public static void finish() {
        if (rects != null) {
            try {
                rects.close();
            } catch (Throwable ignored) {
                // closing best-effort: the device teardown releases everything anyway
            }
            rects = null;
        }
    }

    private static void render(JavaGpuProbe probe) {
        int width = probe.probePixelWidth();
        int height = probe.probePixelHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        if (rects == null) {
            rects = new RectPipeline(probe.probeDevice(), probe.probeQueue(), probe.probeArena(), probe.probeFormat());
        }
        probe.ensureSurfaceConfigured(width, height);
        try (Arena frameArena = Arena.ofConfined();
                GpuSurfaceFrame frame = GpuSurfaceFrame.acquire(probe.probeSurface(), frameArena)) {
            if (!frame.usable()) {
                return;
            }
            MemorySegment encoder = MemorySegment.NULL;
            MemorySegment pass = MemorySegment.NULL;
            MemorySegment commandBuffer = MemorySegment.NULL;
            try {
                encoder = WebGPU.wgpuDeviceCreateCommandEncoder(probe.probeDevice(), MemorySegment.NULL);

                MemorySegment attachment = frameArena.allocate(WGPURenderPassColorAttachment.layout()).fill((byte) 0);
                WGPURenderPassColorAttachment.view(attachment, frame.view());
                WGPURenderPassColorAttachment.depthSlice(attachment, -1);
                WGPURenderPassColorAttachment.loadOp(attachment, WebGPU.WGPULoadOp_Clear());
                WGPURenderPassColorAttachment.storeOp(attachment, WebGPU.WGPUStoreOp_Store());
                MemorySegment clear = WGPURenderPassColorAttachment.clearValue(attachment);
                WGPUColor.r(clear, channel(BACKGROUND, 16));
                WGPUColor.g(clear, channel(BACKGROUND, 8));
                WGPUColor.b(clear, channel(BACKGROUND, 0));
                WGPUColor.a(clear, 1.0);

                MemorySegment passDescriptor = frameArena.allocate(WGPURenderPassDescriptor.layout()).fill((byte) 0);
                WGPURenderPassDescriptor.colorAttachmentCount(passDescriptor, 1);
                WGPURenderPassDescriptor.colorAttachments(passDescriptor, attachment);
                MemorySegment depthView = probe.probeDepthView();
                if (!depthView.equals(MemorySegment.NULL)) {
                    MemorySegment depthAttachment = frameArena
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

                emit(width, height);
                long offsets = rects.upload(width, height);
                rects.draw(pass, offsets, 0, rects.rectCount());

                WebGPU.wgpuRenderPassEncoderEnd(pass);
                WebGPU.wgpuRenderPassEncoderRelease(pass);
                pass = MemorySegment.NULL;

                commandBuffer = WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL);
                MemorySegment commands = frameArena.allocate(WebGPU.C_POINTER);
                commands.set(WebGPU.C_POINTER, 0, commandBuffer);
                WebGPU.wgpuQueueSubmit(probe.probeQueue(), 1, commands);
                frame.present();
                if (!loggedFirst) {
                    loggedFirst = true;
                    System.err.println("[rustvulkan] java splash presented first frame");
                }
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
        }
    }

    /** The frame's bars into the rect batch. Virtual-space math mirrors
     * loading.rs: x_px = vx + width/2 - 320, y_px = vy + height/2 - 240. */
    private static void emit(int width, int height) {
        rects.beginFrame();
        float cx = width / 2.0F - 320.0F;
        float cy = height / 2.0F - 240.0F;
        float barX = cx + 320.0F - BAR_WIDTH / 2.0F;

        // Memory bar at virtual y=20 (near the top), matching vanilla.
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        long total = runtime.totalMemory();
        long used = total - runtime.freeMemory();
        float ratio = max > 0 ? (float) used / max : 0;
        int memoryColor = ratio < 0.75F ? MEMORY_GOOD : ratio < 0.85F ? MEMORY_WARN : MEMORY_LOW;
        long inner = BAR_WIDTH - 2;
        long fill = max > 0 ? inner * used / max : 0;
        long marker = max > 0 ? inner * total / max - 2 : 0;
        bar(barX, cy + 20.0F, fill, memoryColor, marker);

        List<String[]> bars = LoadingScreen.snapshotBars();
        for (int i = 0; i < bars.size(); i++) {
            String[] bar = bars.get(i);
            int step = Integer.parseInt(bar[2]);
            int steps = Integer.parseInt(bar[3]);
            long barFill = inner * (step + 1) / Math.max(1, steps + 1);
            bar(barX, cy + 310.0F + BAR_OFFSET * i, barFill, BAR, -1);
        }
    }

    /** One progress bar at (x, y): border, background track, optional marker,
     * fill. The label/progress text rides the TEXT_HEIGHT gap — a follow-up. */
    private static void bar(float x, float y, long fill, int fillColor, long marker) {
        float trackY = y + TEXT_HEIGHT;
        rect(x, trackY, x + BAR_WIDTH, trackY + BAR_HEIGHT, BAR_BORDER);
        rect(x + 1, trackY + 1, x + BAR_WIDTH - 1, trackY + BAR_HEIGHT - 1, BAR_BACKGROUND);
        if (marker >= 0) {
            rect(x + 1 + marker, trackY + 1, x + 1 + marker + 2, trackY + BAR_HEIGHT - 1, MEMORY_LOW);
        }
        if (fill > 0) {
            rect(x + 1, trackY + 1, x + 1 + Math.min(fill, BAR_WIDTH - 2), trackY + BAR_HEIGHT - 1, fillColor);
        }
    }

    private static void rect(float x0, float y0, float x1, float y1, int rgb) {
        rects.rect(x0, y0, x1, y1, pack(rgb), pack(rgb), 1, 0, 0, 1, 0, 0);
    }

    /** The rect pipeline's packing: r in bits 0..7 through a in bits 24..31. */
    private static int pack(int rgb) {
        return (rgb >> 16 & 255) | (rgb >> 8 & 255) << 8 | (rgb & 255) << 16 | 255 << 24;
    }

    private static double channel(int rgb, int shift) {
        return (rgb >> shift & 255) / 255.0;
    }
}
