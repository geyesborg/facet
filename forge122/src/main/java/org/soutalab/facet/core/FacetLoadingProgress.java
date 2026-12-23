package org.soutalab.facet.core;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Properties;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.ProgressManager;
import org.soutalab.facet.forge.splash.cls.ClsSplash;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.LoadingScreenSurface;
import org.soutalab.facet.vulkan.VulkanBackendAdapter;

/**
 * Forge's loading screen on the client thread. Forge's {@code SplashProgress} thread needs a shared GL context, so it
 * is not started (FacetGllessSplashTransformer); its frame - layout, assets and {@code config/splash.properties} -
 * is drawn natively instead, every time Forge's {@code ProgressManager} reports progress through
 * {@code processWindowMessages}, with a CPU budget throttle.
 */
public final class FacetLoadingProgress {
    private static final long BACKGROUND_INTERVAL_NANOS = 33_000_000L;
    /** Between two looks at the window's messages while the worker draws: a click is noticed this soon. */
    private static final long BACKGROUND_TICK_NANOS = 33_000_000L;
    private static final long DRAG_TICK_NANOS = 8_000_000L;
    private static boolean active;
    private static boolean refreshing;
    private static long nextRefresh;
    private static long startedNanos;
    private static boolean assetsRead;
    private static boolean clsRead;
    private static ClsSplash cls;
    private static BufferedImage logo;
    private static BufferedImage forge;
    private static BufferedImage font;
    private static int[] colors;
    private static boolean showMemory = true;
    private static boolean rotate;
    private static int logoOffset;
    private static int failures;
    private static int presented;

    private FacetLoadingProgress() { }

    public static void start() {
        active = true;
        clsRead = false;
        assetsRead = false;
        failures = 0;
        presented = 0;
        nextRefresh = 0;
        bars = new Bars(List.of());
        startedNanos = System.nanoTime();
    }

    public static void finish() {
        LoadingScreenSurface.noteLoaded();
        active = false;
        cls = null;
        logo = null;
        forge = null;
        font = null;
        Object backend = FacetBackends.current();
        if (backend instanceof VulkanBackendAdapter) {
            try {
                ((VulkanBackendAdapter) backend).finishLoadingProgress();
            } catch (RuntimeException | LinkageError error) {
                System.out.println("[Facet] native loading progress cleanup failed: " + error);
            }
        }
    }

    /** The newest bars and when they were reported; the present worker reads it, so it is replaced, never changed. */
    private record Bars(List<Bar> all) { }

    private record Bar(String title, String message, int step, int steps) { }

    private static volatile Bars bars = new Bars(List.of());

    private static void publishBars() {
        List<Bar> all = new ArrayList<>(4);
        Iterator<ProgressManager.ProgressBar> iterator = ProgressManager.barIterator();
        while (iterator.hasNext()) {
            ProgressManager.ProgressBar bar = iterator.next();
            all.add(new Bar(bar.getTitle(), bar.getMessage(), bar.getStep(), bar.getSteps()));
        }
        bars = new Bars(all);
    }

    /** Forge's choice of bars: the first, and the last two of the rest. */
    private static LoadingScreenSurface.Progress forgeProgress() {
        List<Bar> all = bars.all();
        List<Bar> shown = all.size() <= 3 ? all
                : List.of(all.get(0), all.get(all.size() - 2), all.get(all.size() - 1));
        int count = shown.size();
        String[] titles = new String[count];
        String[] messages = new String[count];
        int[] steps = new int[count];
        int[] totals = new int[count];
        for (int i = 0; i < count; i++) {
            Bar bar = shown.get(i);
            titles[i] = bar.title();
            messages[i] = bar.message();
            steps[i] = bar.step();
            totals[i] = bar.steps();
        }
        return new LoadingScreenSurface.Progress(titles, messages, steps, totals,
                (int) ((System.nanoTime() - startedNanos) / 10_000_000L));
    }

    private static boolean showInBackground(Minecraft mc, VulkanBackendAdapter backend) {
        if (cls == null) {
            if (!assetsRead) {
                assetsRead = true;
                readAssets(mc);
            }
            return backend.showLoadingInBackground(colors, showMemory, rotate, logoOffset, logo, forge, font,
                    FacetLoadingProgress::forgeProgress, BACKGROUND_INTERVAL_NANOS);
        }
        ClsSplash splash = cls;
        if (!splash.enabled()) return false;
        int scale = mc.gameSettings.guiScale;
        boolean unicode = mc.gameSettings.forceUnicodeFont;
        return backend.showLoadingInBackground((width, height) -> {
            ClsSplash.ProgressBars clsBars = new ClsSplash.ProgressBars();
            for (Bar bar : bars.all()) clsBars.add(bar.title(), bar.message(), bar.step(), bar.steps());
            return splash.render(width, height, scale, unicode,
                    clsBars.snapshot((System.nanoTime() - startedNanos) / 1_000_000_000.0));
        }, Math.max(BACKGROUND_INTERVAL_NANOS, splash.intervalNanos()));
    }

    public static void refresh() {
        if (!active || refreshing) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || !mc.isCallingFromMinecraftThread() || mc.world != null) return;
        // Before the throttle: the last report before a long step is the one the worker keeps on the screen.
        publishBars();
        if (failures >= 3 || System.nanoTime() < nextRefresh) return;
        Object current = FacetBackends.current();
        if (!(current instanceof VulkanBackendAdapter)) return;
        VulkanBackendAdapter backend = (VulkanBackendAdapter) current;
        if (!backend.facet$isWindowBackend() || mc.displayWidth <= 0 || mc.displayHeight <= 0) return;
        refreshing = true;
        boolean background = false;
        long frameStart = System.nanoTime();
        try {
            if (!clsRead) {
                clsRead = true;
                cls = ClsSplash.load(mc.gameDir.toPath(), mc.gameSettings.language, (namespace, path) ->
                        openResource(mc, new ResourceLocation(namespace, path)));
            }
            if (showInBackground(mc, backend)) {
                background = true;
                presented++;
                return;
            }
            ClsSplash.ProgressBars clsBars = cls == null ? null : new ClsSplash.ProgressBars();
            // Forge's choice of bars: the first, and the last two of the rest.
            ProgressManager.ProgressBar first = null;
            ProgressManager.ProgressBar penult = null;
            ProgressManager.ProgressBar last = null;
            Iterator<ProgressManager.ProgressBar> iterator = ProgressManager.barIterator();
            while (iterator.hasNext()) {
                ProgressManager.ProgressBar bar = iterator.next();
                if (clsBars != null) clsBars.add(bar.getTitle(), bar.getMessage(), bar.getStep(), bar.getSteps());
                if (first == null) {
                    first = bar;
                } else {
                    penult = last;
                    last = bar;
                }
            }
            if (cls != null) {
                ClsSplash.Progress progress = clsBars.snapshot((frameStart - startedNanos) / 1_000_000_000.0);
                ClsSplash splash = cls;
                try {
                    int scale = mc.gameSettings.guiScale;
                    boolean unicode = mc.gameSettings.forceUnicodeFont;
                    int[] size = backend.presentCustomLoadingProgress(mc.displayWidth, mc.displayHeight,
                            (width, height) -> splash.render(width, height, scale, unicode, progress),
                            first != null && first.getStep() > 0);
                    if (size != null) {
                        if (presented++ == 0) {
                            System.out.println("[Facet] FACET_LOADING_SCREEN first CLS splash frame presented, size="
                                    + size[0] + "x" + size[1]);
                        }
                        return;
                    }
                } catch (RuntimeException | LinkageError error) {
                    splash.noteFailure(error);
                }
                if (!splash.enabled()) cls = null;
            }
            if (!assetsRead) {
                assetsRead = true;
                readAssets(mc);
            }
            List<ProgressManager.ProgressBar> bars = new ArrayList<>(3);
            if (first != null) bars.add(first);
            if (penult != null) bars.add(penult);
            if (last != null) bars.add(last);
            String[] titles = new String[bars.size()];
            String[] messages = new String[bars.size()];
            int[] steps = new int[bars.size()];
            int[] totals = new int[bars.size()];
            for (int i = 0; i < bars.size(); i++) {
                ProgressManager.ProgressBar bar = bars.get(i);
                titles[i] = bar.getTitle();
                messages[i] = bar.getMessage();
                steps[i] = bar.getStep();
                totals[i] = bar.getSteps();
            }
            int angle = (int) ((System.nanoTime() - startedNanos) / 10_000_000L);
            int[] presentedSize = backend.presentLoadingProgress(mc.displayWidth, mc.displayHeight, colors,
                    showMemory, rotate, logoOffset, logo, forge, font, titles, messages, steps, totals, angle);
            if (presented++ == 0) {
                // The size the frame was actually laid out at, not the requested size this passes in: the two
                // differ whenever the window did not get the size the game asked for, and the log line is the
                // record a reader compares against the swapchain's own extent records.
                int sizeWidth = presentedSize != null ? presentedSize[0] : mc.displayWidth;
                int sizeHeight = presentedSize != null ? presentedSize[1] : mc.displayHeight;
                System.out.println("[Facet] FACET_LOADING_SCREEN first Forge splash frame presented, bars="
                        + bars.size() + " size=" + sizeWidth + "x" + sizeHeight);
            }
        } catch (Exception | LinkageError error) {
            failures++;
            System.out.println("[Facet] native loading progress failed: " + error);
            if (failures == 3) {
                // DP-27: refresh() returns at its head from here on, so without this line the splash simply
                // stops mid-startup with nothing naming the stop - three failure lines and then silence,
                // indistinguishable from a finished load.
                System.out.println("[Facet] FACET_LOADING_SCREEN native loading progress disabled after"
                        + " 3 failures; the splash will not refresh again this startup");
            }
        } finally {
            refreshing = false;
            // This frame is drawn on the thread that is loading the game: cap at 10 FPS (100 ms) and never more
            // than ~6% of the thread (16x took), down from 30 FPS / 20% which consumed up to ~120s of a 250-mod
            // startup wall clock on rendering and hashing splash frames.
            long took = System.nanoTime() - frameStart;
            // A frame the present worker draws costs this thread only the tick.
            long interval = background
                    ? (backend.loadingWindowDragged() ? DRAG_TICK_NANOS : BACKGROUND_TICK_NANOS)
                    : cls == null ? 100_000_000L : Math.max(100_000_000L, cls.intervalNanos());
            // A drag step that rebuilds the swapchain leaves at least as long for loading.
            nextRefresh = System.nanoTime() + Math.max(interval, background ? took : 16L * took);
        }
    }

    /** Forge's assets and its {@code config/splash.properties}, with Forge's defaults for anything missing. */
    private static void readAssets(Minecraft mc) {
        Properties config = new Properties();
        File configFile = new File(mc.gameDir, "config/splash.properties");
        if (configFile.isFile()) {
            try (InputStreamReader reader = new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8)) {
                config.load(reader);
            } catch (Exception error) {
                System.out.println("[Facet] FACET_LOADING_SCREEN splash.properties unreadable: " + error);
            }
        }
        colors = new int[] {
                hex(config, "background", 0xFFFFFF), hex(config, "barBorder", 0xC0C0C0), hex(config, "bar", 0xCB3D35),
                hex(config, "barBackground", 0xFFFFFF), hex(config, "memoryGood", 0x78CB34),
                hex(config, "memoryWarn", 0xE6E84A), hex(config, "memoryLow", 0xE42F2F)};
        showMemory = showMemoryValue(config.getProperty("showMemory", "true"));
        rotate = rotateValue(config.getProperty("rotate", "false"));
        logoOffset = logoOffsetValue(config.getProperty("logoOffset", "0"));
        logo = image(mc, new ResourceLocation("textures/gui/title/mojang.png"));
        font = image(mc, new ResourceLocation(config.getProperty("fontTexture", "textures/font/ascii.png")));
        forge = image(mc, new ResourceLocation(config.getProperty("forgeTexture", "fml:textures/gui/forge.png")));
        if (forge == null) {
            forge = image(mc, new ResourceLocation("fml:textures/gui/forge.png"));
        }
    }

    /**
     * Whether the splash {@code showMemory} value keeps the memory bar shown:
     * only an ASCII any-case {@code false} hides it, ASCII-padded like the
     * numeric splash values in this file ({@code Properties.load} keeps a
     * trailing pad, so {@code showMemory=false } used to keep the bar shown). {@code String.equalsIgnoreCase}
     * also folds Unicode case, so a long-s spelling (fal\u017fe) hid the bar
     * instead of reading as an unrecognised value and keeping the default shown
     * like any other mistyped value. Pure and package-private so the contract
     * test can drive it.
     */
    static boolean showMemoryValue(String raw) {
        return raw == null || !asciiEqualsIgnoreCase("false", asciiTrim(raw));
    }

    /**
     * Whether the splash {@code rotate} value turns rotation on: only an
     * ASCII any-case {@code true} does. ASCII-padded like the numeric splash
     * values in this file ({@code Properties.load} keeps a trailing pad, so
     * {@code rotate=true } used to read as off); a control or Unicode pad
     * keeps its pad and stays off like any other unrecognised value. Pure and
     * package-private so the contract test can drive it.
     */
    static boolean rotateValue(String raw) {
        return raw != null && asciiEqualsIgnoreCase("true", asciiTrim(raw));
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

    private static int hex(Properties config, String key, int fallback) {
        return hexValue(config.getProperty(key, "0x" + Integer.toHexString(fallback)), fallback);
    }

    /**
     * The splash {@code logoOffset} value: plain ASCII digits, with a
     * leading {@code -} only before a non-zero value. A control-padded
     * value keeps its pad and falls back, like an em-space pad; only
     * ASCII whitespace trims. {@link Integer#parseInt} alone also accepts
     * a leading {@code +} and non-ASCII digits (Arabic-Indic, fullwidth,
     * through {@code Character.digit}), landing {@code logoOffset=+12} or
     * a Unicode-digit spelling as the canonical offset instead of falling
     * back like every other garbled value in this file.
     */
    static int logoOffsetValue(String raw) {
        String value = asciiTrim(raw);
        int start = value.startsWith("-") ? 1 : 0;
        if (start == value.length()) {
            return 0;
        }
        boolean nonZero = false;
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return 0;
            }
            nonZero |= c != '0';
        }
        if (start == 1 && !nonZero) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    static int hexValue(String raw, int fallback) {
        try {
            return Integer.decode(asciiTrim(raw)) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String asciiTrim(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isAsciiWhitespace(text.charAt(start))) start++;
        while (end > start && isAsciiWhitespace(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000b' || c == '\f';
    }

    private static InputStream openResource(Minecraft mc, ResourceLocation location) {
        try {
            InputStream input = mc.defaultResourcePack.getInputStream(location);
            if (input != null) return input;
        } catch (IOException ignored) {
            // Forge and Facet assets can live directly on the classpath.
        }
        return FacetLoadingProgress.class.getResourceAsStream(
                "/assets/" + location.getNamespace() + "/" + location.getPath());
    }

    /** From the default resource pack, else from the classpath (Forge's own {@code fml} assets live there). */
    private static BufferedImage image(Minecraft mc, ResourceLocation location) {
        try (InputStream input = mc.defaultResourcePack.getInputStream(location)) {
            return ImageIO.read(input);
        } catch (Exception notInPack) {
            String path = "/assets/" + location.getNamespace() + "/" + location.getPath();
            try (InputStream input = FacetLoadingProgress.class.getResourceAsStream(path)) {
                return input == null ? null : ImageIO.read(input);
            } catch (Exception error) {
                return null;
            }
        }
    }
}
