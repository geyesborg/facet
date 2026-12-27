package org.soutalab.facet.vulkan;

import java.awt.image.BufferedImage;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.soutalab.facet.harness.HarnessConfig;

/**
 * The loading screen's own surface (S3-b addendum 4-1): the seat that owns the native loading screen's
 * state - the {@link NativeLoadingScreen} instance and the one-shot presented-image dump - apart from the
 * terrain backend that used to host it inline. Forge's loader supplies the progress and the splash
 * configuration through {@code FacetLoadingProgress} (forge122); this surface draws the frame into its
 * own image and presents it through the window backend's swapchain.
 * <p>
 * The frame is laid out at {@link #layoutSize} rather than at the requested size the caller passes: those
 * are the game's cached display fields, frozen at the requested size for the whole load, while the
 * swapchain this presents through already follows the window. The S3-b dismantling cut this seat out of
 * the monolith ahead of the monolith's removal, and the v0.4.1 clean-room CLS grammar interpreter is
 * planned against this boundary (plan section 8.3, HUD/CLS ruling).
 */
public final class LoadingScreenSurface {
    private static final String FRAME_DUMP_DIR = HarnessConfig.path("frameDumpDir");
    private static final boolean DUMP_LOADING_PROGRESS =
            HarnessConfig.bool("dumpLoadingProgress", false);

    private static volatile boolean loaded;

    /** Forge finished loading, so the window belongs to the game's own frames from here on. */
    public static void noteLoaded() {
        loaded = true;
    }

    /**
     * {@return whether the game is still loading}. It counts from the start of the process and not from the first
     * loading frame, because the game builds its frame target before that one.
     */
    static boolean loading() {
        return !loaded;
    }

    private NativeLoadingScreen screen;
    private boolean dumped;

    /**
     * The size the loading screen is laid out at: the swapchain's extent when it is usable, the requested
     * size otherwise.
     * <p>
     * The request is {@code Minecraft.displayWidth/displayHeight}, which the game initialises to the size
     * it asked the window for and does not refresh while FML loads - the only refresh path
     * ({@code updateDisplay()} reading {@code Display.getWidth()/getHeight()}) runs once before the
     * compositor has settled the window's real size, and then not again until the game loop starts. The
     * swapchain is the opposite: it is rebuilt until its extent matches the surface, and the present blit
     * scales the laid-out image to that whole extent, so laying out at a stale requested size under a
     * differently-sized window presents the splash anisotropically stretched (or clipped, before the first
     * rebuild) for the whole load - the winisol configuration, a 1280x720 request in a 626x1056 pane. The
     * swapchain extent is the area this present actually fills, so it is the layout's measure, and no new
     * native size query is added to the loading thread to get it. When the two agree - the ordinary
     * launch - the result is the requested size unchanged. A non-positive swapchain extent keeps the
     * requested size, as before this decision existed.
     */
    static int[] layoutSize(int requestedWidth, int requestedHeight, int swapchainWidth,
            int swapchainHeight) {
        if (swapchainWidth > 0 && swapchainHeight > 0) {
            return new int[] {swapchainWidth, swapchainHeight};
        }
        return new int[] {requestedWidth, requestedHeight};
    }

    /**
     * Presents one of Forge's loading frames through {@code swapchain}. The caller (the window backend)
     * owns the readiness guards - window-backend state, GPU stall, swapchain rebuild; this method assumes
     * a live swapchain.
     * <p>
     * The present is the swapchain's loading entry ({@link VulkanSwapchain#presentLoadingImage}), not the
     * game frame's: the blit scales the laid-out image over the whole swapchain extent, and the live
     * surface extent is re-asked on every loading present, so a window still settling into its real size
     * (fullscreen applied at the end of {@code Minecraft.init()}, a tiling compositor's pane) rebuilds the
     * swapchain for the next splash frame instead of leaving the stale-extent picture clipped at the
     * window's edge for up to eight throttled presents.
     *
     * @param colors background, barBorder, bar, barBackground, memoryGood, memoryWarn, memoryLow (RGB)
     * @return the size the frame was laid out and presented at
     */
    public int[] present(VulkanContext context, VulkanSwapchain swapchain, int width, int height,
            int[] colors, boolean showMemory, boolean rotate, int logoOffset, BufferedImage logo,
            BufferedImage forge, BufferedImage font, String[] titles, String[] messages, int[] steps,
            int[] totals, int angle) {
        int[] size = layoutSize(width, height, swapchain.width(), swapchain.height());
        if (this.screen == null) this.screen = new NativeLoadingScreen(context);
        NativeLoadingScreen.Style style = style(colors, showMemory, rotate, logoOffset);
        NativeLoadingScreen.Bar[] bars = bars(titles, messages, steps, totals);
        VulkanGlTexture image = this.screen.update(size[0], size[1], style, logo, forge, font, bars, angle);
        String directory = FRAME_DUMP_DIR;
        if (!this.dumped && directory != null
                && DUMP_LOADING_PROGRESS && steps.length > 0 && steps[0] > 0) {
            swapchain.requestPresentedImageDump(java.nio.file.Paths.get(directory, "forge-loading-progress.png"));
            this.dumped = true;
        }
        swapchain.presentLoadingImage(image.image(), image.samplingLayout(), size[0], size[1]);
        return size;
    }

    int[] presentCustom(VulkanContext context, VulkanSwapchain swapchain, int width, int height,
            BiFunction<Integer, Integer, BufferedImage> renderer, boolean progressStarted) {
        int[] size = layoutSize(width, height, swapchain.width(), swapchain.height());
        BufferedImage frame = renderer.apply(size[0], size[1]);
        if (frame == null) return null;
        if (this.screen == null) this.screen = new NativeLoadingScreen(context);
        VulkanGlTexture image = this.screen.upload(frame);
        if (!this.dumped && FRAME_DUMP_DIR != null && DUMP_LOADING_PROGRESS && progressStarted) {
            swapchain.requestPresentedImageDump(java.nio.file.Paths.get(FRAME_DUMP_DIR, "cls-loading-progress.png"));
            this.dumped = true;
        }
        swapchain.presentLoadingImage(image.image(), image.samplingLayout(), size[0], size[1]);
        return size;
    }

    private static NativeLoadingScreen.Style style(int[] colors, boolean showMemory, boolean rotate,
            int logoOffset) {
        NativeLoadingScreen.Style style = new NativeLoadingScreen.Style();
        style.background = colors[0];
        style.barBorder = colors[1];
        style.bar = colors[2];
        style.barBackground = colors[3];
        style.memoryGood = colors[4];
        style.memoryWarn = colors[5];
        style.memoryLow = colors[6];
        style.showMemory = showMemory;
        style.rotate = rotate;
        style.logoOffset = logoOffset;
        return style;
    }

    private static NativeLoadingScreen.Bar[] bars(String[] titles, String[] messages, int[] steps, int[] totals) {
        NativeLoadingScreen.Bar[] bars = new NativeLoadingScreen.Bar[titles.length];
        for (int i = 0; i < bars.length; i++) {
            bars[i] = new NativeLoadingScreen.Bar(titles[i], messages[i], steps[i], totals[i]);
        }
        return bars;
    }

    /** Draws Forge's frame for {@link #showInBackground}; the painter owns its canvas. */
    static Painter forgePainter(int[] colors, boolean showMemory, boolean rotate, int logoOffset,
            BufferedImage logo, BufferedImage forge, BufferedImage font, Supplier<Progress> progress) {
        NativeLoadingScreen screen = new NativeLoadingScreen(null);
        NativeLoadingScreen.Style style = style(colors, showMemory, rotate, logoOffset);
        return (width, height) -> {
            Progress now = progress.get();
            return screen.paint(width, height, style, logo, forge, font,
                    bars(now.titles(), now.messages(), now.steps(), now.totals()), now.angle());
        };
    }

    /** Forge's bars at one moment; the arrays are not written after construction. */
    public record Progress(String[] titles, String[] messages, int[] steps, int[] totals, int angle) {
    }

    /** Paints one loading frame at the asked size, on the present worker. */
    @FunctionalInterface
    public interface Painter {
        BufferedImage paint(int width, int height);
    }

    private static final boolean BACKGROUND =
            loadingThreadPropertyEnabled(System.getProperty("facet.vulkan.loadingThread"));

    /**
     * Whether a written switch value leaves the background loading thread
     * enabled: only an ASCII any-case {@code false} disables it.
     * {@code String.equalsIgnoreCase} also folds Unicode case, so a long-s
     * spelling (fal\u017fe) disabled the background loading thread instead
     * of reading as an unrecognised value and staying enabled like any other
     * mistyped opt-out. Pure and package-private so the contract test can
     * drive it.
     */
    static boolean loadingThreadPropertyEnabled(String prop) {
        return !asciiEqualsIgnoreCase("false", prop);
    }

    private static boolean asciiEqualsIgnoreCase(String expected, String value) {
        if (value == null || value.length() != expected.length()) {
            return false;
        }
        for (int i = 0; i < expected.length(); i++) {
            char a = expected.charAt(i);
            char b = value.charAt(i);
            if (a >= 'A' && a <= 'Z') {
                a = (char) (a + ('a' - 'A'));
            }
            if (b >= 'A' && b <= 'Z') {
                b = (char) (b + ('a' - 'A'));
            }
            if (a != b) {
                return false;
            }
        }
        return true;
    }
    private static final int MAX_BACKGROUND_FAILURES = 3;

    private LoadingFramePresenter background;
    private boolean backgroundRefused;
    /** Wrapper whose images the live presenter acquired from; client-thread only. */
    private VulkanSwapchain backgroundSwapchain;
    /**
     * Client thread: the worker was still mid-frame when stopped, so {@link #backgroundSwapchain} is retained
     * for the late stale verdict the in-flight frame may still publish.
     */
    private boolean backgroundStopUnconfirmed;
    private volatile boolean backgroundStale;
    private volatile Throwable backgroundFailure;
    /** Poisoned-presenter retirements, bounded across rebuilds; worker-only and reset by a presented frame. */
    private int backgroundPoisonFailures;
    /** Written by the worker, read by the client thread after the worker stopped. */
    private int backgroundFrames;
    private long backgroundLastNanos;
    private long backgroundLongestNanos;

    /**
     * Keeps the loading screen moving from the present worker while the calling thread loads the game. Called by the
     * client thread at every progress tick: it starts the worker's drawing, and restarts it after a resize.
     * <p>
     * Only one thread presents at a time. Every client-thread present and every swapchain rebuild calls
     * {@link #stopBackground} first, and the next tick starts the drawing again.
     *
     * @param ensureSwapchain the window backend's own ensure, run with the worker stopped
     * @return false when the caller has to draw the frame itself
     */
    boolean showInBackground(VulkanContext context, Supplier<VulkanSwapchain> ensureSwapchain,
            VulkanSwapchain live, Painter painter, long intervalNanos) {
        if (!BACKGROUND || this.backgroundRefused) return false;
        Throwable failure = this.backgroundFailure;
        if (failure != null) {
            refuseBackground("the present worker failed: " + failure);
            return false;
        }
        requestBackgroundRetirement(live);
        if (this.background != null) {
            if (!live.loadingExtentDrifted()) return true;
            stopBackground();
            if (this.backgroundRefused) return false;
        }
        VulkanSwapchain swapchain = ensureSwapchain.get();
        if (swapchain == null) return true;
        if (!LoadingFramePresenter.supports(swapchain.format(), context.presentEngine().swapchainUsage())) {
            refuseBackground("the swapchain format " + swapchain.format() + " needs a converting blit");
            return false;
        }
        this.backgroundContext = context;
        context.queueAccess().claimWindowThread();
        LoadingFramePresenter presenter;
        try {
            presenter = new LoadingFramePresenter(context, swapchain.swapchain(), swapchain.loadingImages(),
                    swapchain.width(), swapchain.height(), swapchain.format());
        } catch (RuntimeException | LinkageError error) {
            refuseBackground("setup failed: " + error);
            return false;
        }
        this.background = presenter;
        this.backgroundSwapchain = swapchain;
        int[] failures = new int[1];
        context.startPresentIdleTask(() -> backgroundFrame(presenter, painter, intervalNanos, failures));
        return true;
    }

    private VulkanContext backgroundContext;

    private long backgroundFrame(LoadingFramePresenter presenter, Painter painter, long intervalNanos,
            int[] failures) {
        long started = System.nanoTime();
        try {
            BufferedImage picture = painter.paint(presenter.width(), presenter.height());
            if (picture == null) throw new IllegalStateException("the loading picture was refused");
            switch (presenter.present(picture)) {
                case PRESENTED -> {
                    this.backgroundPoisonFailures = 0;
                    if (this.backgroundFrames++ == 0) {
                        System.out.println("[Facet] FACET_LOADING_SCREEN drawn by the present worker, size="
                                + presenter.width() + "x" + presenter.height());
                    }
                    long now = System.nanoTime();
                    if (this.backgroundLastNanos != 0L) {
                        this.backgroundLongestNanos = Math.max(this.backgroundLongestNanos,
                                now - this.backgroundLastNanos);
                    }
                    this.backgroundLastNanos = now;
                }
                case BUSY -> { }
                case STALE -> {
                    this.backgroundStale = true;
                    return -1L;
                }
                case FAILED -> {
                    if (presenter.poisoned()) {
                        return retirePoisonedBackground(
                                new IllegalStateException("the loading frame could not be presented"));
                    }
                    throw new IllegalStateException("the loading frame could not be presented");
                }
            }
            failures[0] = 0;
        } catch (RuntimeException | LinkageError error) {
            if (presenter.poisoned()) {
                return retirePoisonedBackground(error);
            }
            if (++failures[0] >= MAX_BACKGROUND_FAILURES) {
                this.backgroundFailure = error;
                return -1L;
            }
        }
        long took = System.nanoTime() - started;
        // At most half of one core, however large the window is.
        return Math.max(intervalNanos - took, took);
    }

    /**
     * Retires a poisoned presenter with its swapchain: core Vulkan cannot hand an acquired image back, so the
     * next client tick rebuilds the swapchain and builds a fresh presenter. Repeated failures across those
     * rebuilds fall back to the client thread instead of rebuilding forever.
     */
    private long retirePoisonedBackground(Throwable error) {
        this.backgroundStale = true;
        if (++this.backgroundPoisonFailures >= MAX_BACKGROUND_FAILURES) {
            this.backgroundFailure = error;
        }
        return -1L;
    }

    /**
     * Client thread: turns the worker's stale verdict into a swapchain rebuild request. Core Vulkan cannot hand an
     * acquired image back, so the swapchain that fed the poisoned presenter must be retired whether the next tick
     * consumes the verdict, the worker is refused, or loading finishes/deletes before that tick.
     *
     * @return whether a stale verdict was pending and has now been consumed
     */
    private boolean requestBackgroundRetirement(VulkanSwapchain live) {
        if (!this.backgroundStale) return false;
        if (live != null) live.noteLoadingRebuildNeeded();
        if (this.backgroundSwapchain != null) this.backgroundSwapchain.noteLoadingRebuildNeeded();
        this.backgroundStale = false;
        return true;
    }

    /** Client thread: returns once the worker no longer touches the window. */
    void stopBackground() {
        LoadingFramePresenter presenter = this.background;
        if (presenter != null) {
            this.background = null;
            boolean workerStopped = this.backgroundContext.stopPresentIdleTask();
            if (!workerStopped
                    || this.backgroundContext.queueAccess().waitIdle(this.backgroundContext.queue())
                            != org.lwjgl.vulkan.VK10.VK_SUCCESS) {
                // The worker or the GPU may still use the handles, so they are left to the process teardown.
                boolean retired = requestBackgroundRetirement(null);
                if (workerStopped || retired) {
                    this.backgroundSwapchain = null;
                } else {
                    this.backgroundStopUnconfirmed = true;
                }
                refuseBackground("the present worker did not stop");
                return;
            }
            presenter.delete();
        }
        if (this.backgroundStopUnconfirmed) {
            if (requestBackgroundRetirement(null)) {
                this.backgroundStopUnconfirmed = false;
                this.backgroundSwapchain = null;
            }
            return;
        }
        requestBackgroundRetirement(null);
        this.backgroundSwapchain = null;
    }

    private void refuseBackground(String reason) {
        this.backgroundRefused = true;
        System.out.println("[Facet] FACET_LOADING_SCREEN drawn by the client thread: " + reason);
        stopBackground();
    }

    /**
     * Releases the native screen once loading is finished, when {@code settleGpu} reports the GPU has
     * settled; without a settle the screen is kept, exactly as the backend's inline form did.
     */
    public void finish(BooleanSupplier settleGpu) {
        stopBackground();
        if (this.backgroundFrames > 0) {
            System.out.println("[Facet] FACET_LOADING_SCREEN present worker frames=" + this.backgroundFrames
                    + " longestGapMs=" + this.backgroundLongestNanos / 1_000_000L);
            this.backgroundFrames = 0;
            this.backgroundLastNanos = 0L;
            this.backgroundLongestNanos = 0L;
        }
        if (this.screen != null && settleGpu.getAsBoolean()) {
            this.screen.delete();
            this.screen = null;
        }
    }

    /** Unconditional release, for the owning backend's full teardown (the GPU is already settled there). */
    public void delete() {
        stopBackground();
        if (this.screen != null) {
            this.screen.delete();
            this.screen = null;
        }
    }
}
