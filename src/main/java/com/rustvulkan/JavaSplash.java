package com.rustvulkan;

import com.rustvulkan.javagpu.GpuSurfaceFrame;
import com.rustvulkan.javagpu.RectPipeline;
import com.rustvulkan.javagpu.TexturedRectPipeline;
import com.rustvulkan.javagpu.Wgpu;
import com.rustvulkan.wgpu.WGPUExtent3D;
import com.rustvulkan.wgpu.WGPUOrigin3D;
import com.rustvulkan.wgpu.WGPUTexelCopyBufferLayout;
import com.rustvulkan.wgpu.WGPUTexelCopyTextureInfo;
import com.rustvulkan.wgpu.WGPUTextureDescriptor;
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
    private static long frameNanos;
    private static long startNanos;

    /** One splash frame per refresh of the fastest connected display: more
     * would only take client-thread time away from loading. Read once. */
    private static long frameNanos() {
        if (frameNanos == 0) {
            int hz = 0;
            try {
                for (java.awt.GraphicsDevice device
                        : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                    hz = Math.max(hz, device.getDisplayMode().getRefreshRate());
                }
            } catch (Throwable headless) {
                // unknown: the fallback below
            }
            frameNanos = 1_000_000_000L / Math.min(Math.max(hz, 60), 1000);
        }
        return frameNanos;
    }

    // config/splash.properties, with Forge's SplashProgress keys and defaults.
    private static int background = 0xFFFFFF;
    private static int barBorder = 0xC0C0C0;
    private static int barColor = 0xCB3D35;
    private static int barBackground = 0xFFFFFF;
    private static int memoryGood = 0x78CB34;
    private static int memoryWarn = 0xE6E84A;
    private static int memoryLow = 0xE42F2F;
    private static int fontColor = 0x000000;
    private static boolean rotate;
    private static boolean showMemory = true;
    private static int logoOffset;
    private static String fontPath = "textures/font/ascii.png";
    private static String logoPath = "textures/gui/title/mojang.png";
    private static String forgePath = "fml:textures/gui/forge.png";
    private static java.io.File miscPack = new java.io.File("resources");
    private static boolean configLoaded;

    /** Reads {@code config/splash.properties} once (the game directory is the
     * working directory). A missing file or a malformed value keeps Forge's
     * default for that key. */
    private static void loadConfig() {
        configLoaded = true;
        java.util.Properties config = new java.util.Properties();
        java.io.File file = new java.io.File("config/splash.properties");
        if (file.isFile()) {
            try (java.io.Reader in = java.nio.file.Files.newBufferedReader(file.toPath())) {
                config.load(in);
            } catch (java.io.IOException | IllegalArgumentException unreadable) {
                config.clear();
            }
        }
        background = hex(config, "background", background);
        fontColor = hex(config, "font", fontColor);
        barBorder = hex(config, "barBorder", barBorder);
        barColor = hex(config, "bar", barColor);
        barBackground = hex(config, "barBackground", barBackground);
        memoryGood = hex(config, "memoryGood", memoryGood);
        memoryWarn = hex(config, "memoryWarn", memoryWarn);
        memoryLow = hex(config, "memoryLow", memoryLow);
        logoOffset = hex(config, "logoOffset", 0);
        rotate = Boolean.parseBoolean(config.getProperty("rotate", "false").trim());
        showMemory = Boolean.parseBoolean(config.getProperty("showMemory", "true").trim());
        fontPath = config.getProperty("fontTexture", fontPath).trim();
        logoPath = config.getProperty("logoTexture", logoPath).trim();
        forgePath = config.getProperty("forgeTexture", forgePath).trim();
        miscPack = new java.io.File(config.getProperty("resourcePackPath", "resources").trim());
    }

    private static int hex(java.util.Properties config, String key, int fallback) {
        String value = config.getProperty(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.decode(value.trim());
        } catch (NumberFormatException malformed) {
            return fallback;
        }
    }

    /** A splash texture by resource location: Forge's misc resource pack
     * folder first, then the classpath (the game and Forge jars). Null when
     * neither has it. Resource packs are not loaded this early in vanilla either. */
    private static java.io.InputStream open(String location) throws java.io.IOException {
        int colon = location.indexOf(':');
        String path = "assets/" + (colon < 0 ? "minecraft" : location.substring(0, colon)) + "/"
                + location.substring(colon + 1);
        java.io.File override = new java.io.File(miscPack, path);
        if (override.isFile()) {
            return java.nio.file.Files.newInputStream(override.toPath());
        }
        return JavaSplash.class.getClassLoader().getResourceAsStream(path);
    }

    private static RectPipeline rects;
    private static TexturedRectPipeline texRects;
    private static MemorySegment fontTexture = MemorySegment.NULL;
    private static MemorySegment fontView = MemorySegment.NULL;
    private static MemorySegment fontGroup = MemorySegment.NULL;
    private static MemorySegment logoTexture = MemorySegment.NULL;
    private static MemorySegment logoView = MemorySegment.NULL;
    private static MemorySegment logoGroup = MemorySegment.NULL;
    private static MemorySegment mojangTexture = MemorySegment.NULL;
    private static MemorySegment mojangView = MemorySegment.NULL;
    private static MemorySegment mojangGroup = MemorySegment.NULL;
    private static int logoW;
    private static int logoFrames = 1;
    private static int angle;
    private static int[] charWidth;
    private static int fontW;
    private static int fontH;
    private static boolean fontTried;
    private static long lastFrameNanos;
    /** Client-thread time the last splash frame took. */
    private static long frameCostNanos;
    private static boolean failed;
    private static boolean loggedFirst;

    private JavaSplash() {
    }

    /** Renders one splash frame when due. Called from the LoadingScreen bar
     * hooks and its daemon wake; throttled to one frame per 16 ms. */
    public static void renderFrame() {
        if (failed || !LoadingScreen.splashActive() || !JavaGpuProbe.active()
                || !LoadingScreen.onClientThread()) {
            return;
        }
        JavaGpuProbe probe = JavaGpuProbe.activeProbe();
        if (probe == null) {
            return;
        }
        long now = System.nanoTime();
        // One frame per refresh, and never more than a quarter of the client
        // thread: on a software (CPU) adapter one splash frame takes tens of
        // milliseconds, and drawing one per refresh made loading several
        // times slower than the loading itself.
        if (now - lastFrameNanos < Math.max(frameNanos(), frameCostNanos * 4)) {
            return;
        }
        lastFrameNanos = now;
        synchronized (probe) {
            if (!LoadingScreen.splashActive()) {
                return;
            }
            try {
                render(probe);
                frameCostNanos = System.nanoTime() - now;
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
        if (texRects != null) {
            try {
                texRects.close();
            } catch (Throwable ignored) {
                // same best-effort close
            }
            texRects = null;
        }
        fontGroup = MemorySegment.NULL;
    }

    private static void render(JavaGpuProbe probe) {
        int width = probe.probePixelWidth();
        int height = probe.probePixelHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        if (rects == null) {
            rects = new RectPipeline(probe.probeDevice(), probe.probeQueue(), probe.probeArena(), probe.probeFormat());
            texRects = new TexturedRectPipeline(probe.probeDevice(), probe.probeQueue(), probe.probeArena(),
                    probe.probeFormat());
        }
        if (!configLoaded) {
            loadConfig();
        }
        if (!fontTried) {
            loadFont(probe);
        }
        if (fontGroup.equals(MemorySegment.NULL) && !fontView.equals(MemorySegment.NULL)) {
            fontGroup = texRects.bindGroupFor(0x70000001, fontView);
        }
        if (logoGroup.equals(MemorySegment.NULL) && !logoView.equals(MemorySegment.NULL)) {
            logoGroup = texRects.bindGroupFor(0x70000002, logoView);
        }
        if (mojangGroup.equals(MemorySegment.NULL) && !mojangView.equals(MemorySegment.NULL)) {
            mojangGroup = texRects.bindGroupFor(0x70000003, mojangView);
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
                WGPUColor.r(clear, channel(background, 16));
                WGPUColor.g(clear, channel(background, 8));
                WGPUColor.b(clear, channel(background, 0));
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
                // Forge's splash advances the logo one step per frame at its
                // 100 fps cap; the same pace by the clock, whatever the
                // refresh rate this splash is drawn at.
                long clock = System.nanoTime();
                if (startNanos == 0) {
                    startNanos = clock;
                }
                angle = (int) ((clock - startNanos) / 10_000_000L);
                long offsets = rects.upload(width, height);
                long texOffsets = 0;
                int total = 0;
                if (texRects != null && texRects.rectCount() > 0) {
                    texOffsets = texRects.upload(width, height);
                    total = texRects.rectCount();
                }
                // Z-order: mojang logo under everything, then the bars, then
                // the text over the bars, the forge logo topmost.
                if (total > 0 && mojangCount > 0 && !mojangGroup.equals(MemorySegment.NULL)) {
                    texRects.draw(pass, texOffsets, mojangGroup, 0, mojangCount);
                }
                rects.draw(pass, offsets, 0, rects.rectCount());
                if (total > 0) {
                    int fontEnd = Math.min(logoSplit, total);
                    if (fontEnd > mojangCount && !fontGroup.equals(MemorySegment.NULL)) {
                        texRects.draw(pass, texOffsets, fontGroup, mojangCount, fontEnd - mojangCount);
                    }
                    if (total > fontEnd && !logoGroup.equals(MemorySegment.NULL)) {
                        texRects.draw(pass, texOffsets, logoGroup, fontEnd, total - fontEnd);
                    }
                }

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
        if (texRects != null) {
            texRects.beginFrame();
        }
        float cx = width / 2.0F - 320.0F;
        float cy = height / 2.0F - 240.0F;
        float barX = cx + 320.0F - BAR_WIDTH / 2.0F;

        // The mojang logo first — it sits under the bars and text, a 512x512
        // virtual quad centred on the window exactly like vanilla.
        if (texRects != null && !mojangView.equals(MemorySegment.NULL)) {
            // Vanilla modulates both logos with the background colour.
            texRects.rect(cx + 320.0F - 256.0F, cy + 240.0F - 256.0F,
                    cx + 320.0F + 256.0F, cy + 240.0F + 256.0F,
                    0, 0, 1, 1, pack(background), 1, 0, 0, 1, 0, 0);
            mojangCount = 1;
        } else {
            mojangCount = 0;
        }

        // Memory bar at virtual y=20 (near the top), matching vanilla.
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        long total = runtime.totalMemory();
        long used = total - runtime.freeMemory();
        float ratio = max > 0 ? (float) used / max : 0;
        int memoryColor = ratio < 0.75F ? memoryGood : ratio < 0.85F ? memoryWarn : memoryLow;
        long inner = BAR_WIDTH - 2;
        long fill = max > 0 ? inner * used / max : 0;
        long marker = max > 0 ? inner * total / max - 2 : 0;
        if (showMemory) {
            float memY = cy + 20.0F;
            text("Memory Used / Total", barX, memY, 2.0F, fontColor);
            bar(barX, memY, fill, memoryColor, marker);
            String memLabel = String.format("%4d MB / %4d MB", used / 1048576, max / 1048576);
            centered(memLabel, barX, memY + TEXT_HEIGHT);
        }

        // Vanilla's SplashProgress draws at most three bars: the first, the
        // penultimate and the last — the stack never overflows the window.
        List<String[]> bars = LoadingScreen.snapshotBars();
        if (!bars.isEmpty()) {
            String[] first = bars.get(0);
            String[] penult = bars.size() > 2 ? bars.get(bars.size() - 2) : null;
            String[] last = bars.size() > 1 ? bars.get(bars.size() - 1) : null;
            float barY = cy + 310.0F;
            barY = emitBar(first, barX, barY, inner);
            if (penult != null) {
                barY = emitBar(penult, barX, barY, inner);
            }
            if (last != null) {
                emitBar(last, barX, barY, inner);
            }
        }

        // The forge logo bottom-right, frame-animated like vanilla: the frame
        // advances every five rendered frames; the strip's v range selects it.
        logoSplit = texRects == null ? 0 : texRects.rectCount();
        if (texRects != null && !logoView.equals(MemorySegment.NULL)) {
            float fw = logoW / 2.0F;
            float centerX = width - fw - logoOffset;
            float centerY = height - fw - logoOffset;
            int frame = logoFrames > 1 ? (angle / 5) % logoFrames : 0;
            float v0 = (float) frame / logoFrames;
            float v1 = (float) (frame + 1) / logoFrames;
            // rotate=true spins the logo one degree per frame about its
            // centre (glRotatef(angle, 0, 0, 1) in y-down pixel space).
            double turn = rotate ? Math.toRadians(angle) : 0.0;
            float cos = (float) Math.cos(turn);
            float sin = (float) Math.sin(turn);
            texRects.rect(-fw, -fw, fw, fw, 0, v0, 1, v1, pack(background),
                    cos, sin, -sin, cos, centerX, centerY);
        }
    }

    private static int logoSplit;
    private static int mojangCount;

    private static float emitBar(String[] bar, float barX, float barY, long inner) {
        int step = Integer.parseInt(bar[2]);
        int steps = Integer.parseInt(bar[3]);
        long barFill = inner * (step + 1) / Math.max(1, steps + 1);
        String label = bar[1] == null || bar[1].isEmpty() ? bar[0] : bar[0] + " - " + bar[1];
        text(label, barX, barY, 2.0F, fontColor);
        bar(barX, barY, barFill, barColor, -1);
        centered(step + "/" + steps, barX, barY + TEXT_HEIGHT);
        return barY + BAR_OFFSET;
    }

    /** The progress text centered inside the bar track: loading.rs subtracts
     * the width in unscaled glyph units, which in scaled pixels is exactly
     * width/2 — half the visual width, i.e. true centering. */
    private static void centered(String value, float barX, float trackY) {
        int width = textWidth(value, 2.0F);
        text(value, barX + 1 + (BAR_WIDTH - 2) / 2.0F - width / 2.0F, trackY + 3.0F, 2.0F, fontColor);
    }

    /** One progress bar at (x, y): border, background track, optional marker,
     * fill. The label/progress text rides the TEXT_HEIGHT gap — a follow-up. */
    private static void bar(float x, float y, long fill, int fillColor, long marker) {
        float trackY = y + TEXT_HEIGHT;
        rect(x, trackY, x + BAR_WIDTH, trackY + BAR_HEIGHT, barBorder);
        rect(x + 1, trackY + 1, x + BAR_WIDTH - 1, trackY + BAR_HEIGHT - 1, barBackground);
        if (marker >= 0) {
            rect(x + 1 + marker, trackY + 1, x + 1 + marker + 2, trackY + BAR_HEIGHT - 1, memoryLow);
        }
        if (fill > 0) {
            rect(x + 1, trackY + 1, x + 1 + Math.min(fill, BAR_WIDTH - 2), trackY + BAR_HEIGHT - 1, fillColor);
        }
    }

    /** Vanilla's ascii font metrics, scanned from the texture exactly like
     * loading.rs: cell = w/16, scale = 8/cell, width = rightmost ink + 1. */
    private static void loadFont(JavaGpuProbe probe) {
        fontTried = true;
        try (java.io.InputStream in = open(fontPath)) {
            if (in == null) {
                return;
            }
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(in);
            fontW = image.getWidth();
            fontH = image.getHeight();
            int[] argb = image.getRGB(0, 0, fontW, fontH, null, 0, fontW);
            int cellW = Math.max(1, fontW / 16);
            int cellH = Math.max(1, fontH / 16);
            double scale = 8.0 / cellW;
            charWidth = new int[256];
            java.util.Arrays.fill(charWidth, 4);
            for (int c = 0; c < 256; c++) {
                int cx = c % 16;
                int cy = c / 16;
                int right = 0;
                columns: for (int col = cellW - 1; col >= 0; col--) {
                    for (int row = 0; row < cellH; row++) {
                        int x = cx * cellW + col;
                        int y = cy * cellH + row;
                        if ((argb[y * fontW + x] >>> 24) != 0) {
                            right = col + 1;
                            break columns;
                        }
                    }
                }
                charWidth[c] = (int) (0.5 + right * scale) + 1;
            }
            charWidth[32] = 4;
            MemorySegment[] uploaded = uploadTexture(probe, argb, fontW, fontH);
            fontTexture = uploaded[0];
            fontView = uploaded[1];
        } catch (Throwable t) {
            System.err.println("[rustvulkan] java splash font unavailable: " + t);
        }
        loadForgeLogo(probe);
        // The centered mojang logo — vanilla draws it as a 512x512 virtual
        // quad tinted with the background colour (white: unmodulated).
        try (java.io.InputStream in = open(logoPath)) {
            if (in != null) {
                java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(in);
                int w = image.getWidth();
                int h = image.getHeight();
                int[] argb = image.getRGB(0, 0, w, h, null, 0, w);
                MemorySegment[] uploaded = uploadTexture(probe, argb, w, h);
                mojangTexture = uploaded[0];
                mojangView = uploaded[1];
            }
        } catch (Throwable t) {
            System.err.println("[rustvulkan] java splash mojang logo unavailable: " + t);
        }
    }

    /** The animated forge logo strip (the hammer-and-anvil) from the classpath,
     * exactly vanilla's {@code fml:textures/gui/forge.png}: a vertical strip of
     * square frames when the height is a multiple of the width. */
    private static void loadForgeLogo(JavaGpuProbe probe) {
        try (java.io.InputStream in = open(forgePath)) {
            if (in == null) {
                return;
            }
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(in);
            logoW = image.getWidth();
            int h = image.getHeight();
            logoFrames = h > logoW && h % logoW == 0 ? h / logoW : 1;
            int[] argb = image.getRGB(0, 0, logoW, h, null, 0, logoW);
            MemorySegment[] uploaded = uploadTexture(probe, argb, logoW, h);
            logoTexture = uploaded[0];
            logoView = uploaded[1];
        } catch (Throwable t) {
            System.err.println("[rustvulkan] java splash forge logo unavailable: " + t);
        }
    }

    /** RGBA pixels into a new texture; returns [texture, view]. */
    private static MemorySegment[] uploadTexture(JavaGpuProbe probe, int[] argb, int w, int h) {
        Arena arena = probe.probeArena();
        MemorySegment extent = arena.allocate(WGPUExtent3D.layout()).fill((byte) 0);
        WGPUExtent3D.width(extent, w);
        WGPUExtent3D.height(extent, h);
        WGPUExtent3D.depthOrArrayLayers(extent, 1);
        MemorySegment descriptor = arena.allocate(WGPUTextureDescriptor.layout()).fill((byte) 0);
        WGPUTextureDescriptor.usage(descriptor, Wgpu.TEXTURE_USAGE_COPY_DST | Wgpu.TEXTURE_USAGE_TEXTURE_BINDING);
        WGPUTextureDescriptor.dimension(descriptor, WebGPU.WGPUTextureDimension_2D());
        WGPUTextureDescriptor.size(descriptor, extent);
        WGPUTextureDescriptor.format(descriptor, WebGPU.WGPUTextureFormat_RGBA8Unorm());
        WGPUTextureDescriptor.mipLevelCount(descriptor, 1);
        WGPUTextureDescriptor.sampleCount(descriptor, 1);
        MemorySegment texture = WebGPU.wgpuDeviceCreateTexture(probe.probeDevice(), descriptor);
        MemorySegment view = WebGPU.wgpuTextureCreateView(texture, MemorySegment.NULL);
        int stride = w * 4;
        int paddedStride = (stride + 255) & ~255;
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment data = scratch.allocate((long) paddedStride * h);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int c = argb[y * w + x];
                    long at = (long) y * paddedStride + x * 4;
                    data.set(java.lang.foreign.ValueLayout.JAVA_BYTE, at, (byte) (c >> 16));
                    data.set(java.lang.foreign.ValueLayout.JAVA_BYTE, at + 1, (byte) (c >> 8));
                    data.set(java.lang.foreign.ValueLayout.JAVA_BYTE, at + 2, (byte) c);
                    data.set(java.lang.foreign.ValueLayout.JAVA_BYTE, at + 3, (byte) (c >>> 24));
                }
            }
            MemorySegment destination = scratch.allocate(WGPUTexelCopyTextureInfo.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.texture(destination, texture);
            WGPUTexelCopyTextureInfo.mipLevel(destination, 0);
            WGPUTexelCopyTextureInfo.aspect(destination, WebGPU.WGPUTextureAspect_All());
            MemorySegment origin = scratch.allocate(WGPUOrigin3D.layout()).fill((byte) 0);
            WGPUTexelCopyTextureInfo.origin(destination, origin);
            MemorySegment dataLayout = scratch.allocate(WGPUTexelCopyBufferLayout.layout()).fill((byte) 0);
            WGPUTexelCopyBufferLayout.offset(dataLayout, 0);
            WGPUTexelCopyBufferLayout.bytesPerRow(dataLayout, paddedStride);
            WGPUTexelCopyBufferLayout.rowsPerImage(dataLayout, h);
            MemorySegment writeExtent = scratch.allocate(WGPUExtent3D.layout()).fill((byte) 0);
            WGPUExtent3D.width(writeExtent, w);
            WGPUExtent3D.height(writeExtent, h);
            WGPUExtent3D.depthOrArrayLayers(writeExtent, 1);
            WebGPU.wgpuQueueWriteTexture(probe.probeQueue(), destination, data, (long) paddedStride * h,
                    dataLayout, writeExtent);
        }
        return new MemorySegment[] { texture, view };
    }

    /** Splash text at virtual-space pixel position (x, y), scale 2 like
     * loading.rs: glyph quads are cell-sized times scale, pen advances by
     * char_width times scale. Returns nothing; empty glyphs are skipped. */
    private static void text(String value, float x, float y, float scale, int rgb) {
        if (charWidth == null || texRects == null) {
            return;
        }
        int cellW = Math.max(1, fontW / 16);
        int cellH = Math.max(1, fontH / 16);
        float pen = 0;
        int packed = pack(rgb);
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            int c = ch < 256 ? ch : '?';
            if (c != 32) {
                int cx = c % 16;
                int cy = c / 16;
                // Vanilla crops the glyph to the advance width minus one
                // column (in 8px-cell units) instead of drawing the whole
                // cell — otherwise every glyph is padded out to 8 pixels.
                double cellScale = 8.0 / cellW;
                int drawn = Math.max(1, (int) ((charWidth[c] - 1) / cellScale));
                drawn = Math.min(drawn, cellW);
                float u0 = (float) (cx * cellW) / fontW;
                float v0 = (float) (cy * cellH) / fontH;
                float u1 = (float) (cx * cellW + drawn) / fontW;
                float v1 = (float) (cy * cellH + cellH) / fontH;
                float gx = x + pen;
                float size = drawn * scale;
                texRects.rect(gx, y, gx + size, y + cellH * scale, u0, v0, u1, v1, packed, 1, 0, 0, 1, 0, 0);
            }
            pen += charWidth[c] * scale;
        }
    }

    private static int textWidth(String value, float scale) {
        if (charWidth == null) {
            return 0;
        }
        float width = 0;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            width += charWidth[ch < 256 ? ch : '?'] * scale;
        }
        return (int) width;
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
