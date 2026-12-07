package com.rustvulkan;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;

/**
 * Feeds the native loading screen. Rust draws Forge's splash layout itself; this
 * only reports what that layout shows — the {@code ProgressManager} bars, heap use,
 * the {@code splash.properties} look and a pending {@code SplashProgress.confirm}
 * prompt. Bars are pushed by mixins on {@code ProgressManager} as they change; a
 * daemon thread publishes a snapshot when woken (or once a second, for the memory
 * bar), so nothing here touches GL, the splash thread or the feed ring.
 */
public final class LoadingScreen implements Runnable {

    private static final String FORGE_TEXTURE = "assets/fml/textures/gui/forge.png";
    private static final String VANILLA_TEXTURE = "assets/minecraft/textures/gui/title/mojang.png";
    /** Longest wait between publishes with no bar change: the memory bar's refresh. */
    private static final long IDLE_NANOS = 1_000_000_000L;
    /** Shortest gap between publishes: steps arriving faster coalesce. */
    private static final long COALESCE_MS = 16;

    private static volatile boolean done;
    private static volatile boolean owns;
    private static volatile String warning;
    private static volatile String prompt;

    private final File gameDir;
    private final Properties config = new Properties();
    private long configStamp = Long.MIN_VALUE;
    private List<String> roots = List.of();

    /** One {@code ProgressManager} bar as last reported by its own thread. The
     * loading thread reads only these copies: it never touches a Forge class (during
     * launch the class loader is still registering transformers, and a concurrent
     * load poisons the class for the whole game) and needs no reflection. */
    private static final class Bar {
        final Object source;
        final String title;
        final int steps;
        int step;
        String message;

        Bar(Object source, String title, int steps, int step, String message) {
            this.source = source;
            this.title = title;
            this.steps = steps;
            this.step = step;
            this.message = message;
        }
    }

    /** Mirror of {@code ProgressManager}'s bar stack, in push order (guarded by itself). */
    private static final List<Bar> BARS = new ArrayList<>();
    private static volatile Thread thread;

    private LoadingScreen(File gameDir) {
        this.gameDir = gameDir;
    }

    static void start(File gameDir) {
        LoadingScreen screen = new LoadingScreen(gameDir == null ? new File(".") : gameDir);
        screen.refreshConfig();
        // splash.properties enabled=false keeps meaning "no splash" — native included.
        if ("false".equalsIgnoreCase(screen.config.getProperty("enabled", "true").trim())) {
            return;
        }
        owns = true;
        Thread worker = new Thread(screen, "rustvulkan-loading");
        worker.setDaemon(true);
        thread = worker;
        worker.start();
    }

    // ProgressManagerMixin / ProgressBarMixin, on whichever thread drives the bar.
    // Each copies the bar's values and wakes the loading thread; nothing else.

    public static void barPush(net.minecraftforge.fml.common.ProgressManager.ProgressBar bar) {
        if (!owns || done || bar == null) {
            return;
        }
        synchronized (BARS) {
            for (Bar known : BARS) {
                if (known.source == bar) {
                    return; // Cleanroom's push overloads both report the same bar
                }
            }
            BARS.add(new Bar(bar, bar.getTitle(), bar.getSteps(), bar.getStep(), bar.getMessage()));
        }
        wake();
    }

    /** A copy of the current bars for the Java splash renderer: parallel
     * arrays [title|message, step, steps] flattened as objects — simple and
     * allocation-light enough at splash rates. */
    public static java.util.List<String[]> snapshotBars() {
        synchronized (BARS) {
            java.util.List<String[]> out = new java.util.ArrayList<>(BARS.size());
            for (Bar known : BARS) {
                out.add(new String[] { known.title, known.message,
                        String.valueOf(known.step), String.valueOf(known.steps) });
            }
            return out;
        }
    }

    /** Whether the loading splash should still render: mirrors ownsSplash. */
    public static boolean splashActive() {
        return ownsSplash();
    }

    public static void barStep(net.minecraftforge.fml.common.ProgressManager.ProgressBar bar) {
        if (!owns || done) {
            return;
        }
        synchronized (BARS) {
            for (Bar known : BARS) {
                if (known.source == bar) {
                    known.step = bar.getStep();
                    known.message = bar.getMessage();
                    break;
                }
            }
        }
        wake();
    }

    public static void barPop(net.minecraftforge.fml.common.ProgressManager.ProgressBar bar) {
        if (!owns || done) {
            return;
        }
        synchronized (BARS) {
            BARS.removeIf(known -> known.source == bar);
        }
        wake();
    }

    private static void wake() {
        Thread worker = thread;
        if (worker != null) {
            LockSupport.unpark(worker);
        }
        pumpWindow();
        JavaSplash.renderFrame();
    }

    // With Forge's splash stood down nothing processes the game window's
    // messages during mod loading. Windows then treats the window as hung and
    // Explorer (taskbar, Start, Alt+Tab) stalls waiting on it. Progress-bar
    // calls on the window's own thread pump it, at most every 16 ms.
    private static volatile Thread windowThread;
    private static long lastPumpNanos;

    /** Game-window creation (client thread): the thread that may pump it. */
    public static void windowCreated() {
        windowThread = Thread.currentThread();
    }

    /** Whether the calling thread is the client thread — the only thread that
     * may load GPU classes during launch without racing Foundation's
     * transformer registration (the invalid-classes crash). */
    public static boolean onClientThread() {
        return Thread.currentThread() == windowThread;
    }

    private static void pumpWindow() {
        if (!owns || done || Thread.currentThread() != windowThread) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastPumpNanos < 16_000_000L) {
            return;
        }
        lastPumpNanos = now;
        try {
            org.lwjgl.opengl.Display.processMessages();
        } catch (Throwable unavailable) {
            windowThread = null;
        }
    }

    /** The native screen replaces Forge's splash: Forge's own splash thread,
     * shared GL context and frame sync stay off ({@code SplashProgressMixin}). */
    public static boolean ownsSplash() {
        return owns && !done;
    }

    /** Real frames are flowing: stop reporting and release the window to them. */
    static void finish() {
        if (!done) {
            done = true;
            JavaSplash.finish();
            NativeRender.loadingFinish();
            synchronized (BARS) {
                BARS.clear();
            }
            wake();
        }
    }

    /**
     * {@code SplashProgress.confirm} while Forge's splash is off: shows the prompt
     * natively and waits for a key exactly like Forge's version (any key confirms,
     * Escape declines, five-minute auto-confirm). Runs on the loading thread that
     * called confirm; key events arrive through the normal window bridge.
     */
    public static boolean confirm(String text, String promptText) {
        warning = text;
        prompt = promptText;
        wake();
        try {
            long deadline = System.currentTimeMillis() + 300_000L;
            while (System.currentTimeMillis() < deadline) {
                org.lwjgl.opengl.Display.processMessages();
                while (org.lwjgl.input.Keyboard.next()) {
                    if (org.lwjgl.input.Keyboard.getEventKeyState()) {
                        return org.lwjgl.input.Keyboard.getEventKey() != org.lwjgl.input.Keyboard.KEY_ESCAPE;
                    }
                }
                try {
                    Thread.sleep(25);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return true;
                }
            }
            RustVulkanMod.LOGGER.warn("Warning confirmation timed out after 5 min, auto-confirming");
            return true;
        } finally {
            warning = null;
            prompt = null;
            wake();
        }
    }

    @Override
    public void run() {
        String published = null;
        long nextConfig = 0;
        while (!done) {
            try {
                // The config file and asset roots change rarely: check them once a second.
                long now = System.currentTimeMillis();
                if (now >= nextConfig) {
                    nextConfig = now + 1000;
                    refreshConfig();
                }
                // Unchanged snapshots aren't republished, so Rust doesn't redraw for nothing.
                String snapshot = snapshot();
                if (!snapshot.equals(published)) {
                    NativeRender.loadingSet(snapshot);
                    published = snapshot;
                }
                // No splash render here: the daemon must not touch the probe
                // classes during launch — loading them off the client thread
                // races Foundation's transformer registration and poisons the
                // class for the whole session (the documented invalid-classes
                // crash). Bar hooks fire on the client thread and render there.
            } catch (Throwable t) {
                // A malformed config value or a transient failure: the next pass retries.
            }
            // Sleep until a bar changes (the mixins wake this thread) or a second
            // passes for the memory bar; then hold off briefly so a burst of steps
            // coalesces into one publish.
            LockSupport.parkNanos(IDLE_NANOS);
            try {
                Thread.sleep(COALESCE_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void refreshConfig() {
        File file = new File(gameDir, "config/splash.properties");
        long stamp = file.exists() ? file.lastModified() : -1;
        if (stamp != configStamp) {
            configStamp = stamp;
            config.clear();
            if (stamp >= 0) {
                try (InputStreamReader in = new InputStreamReader(Files.newInputStream(file.toPath()), StandardCharsets.UTF_8)) {
                    config.load(in);
                } catch (IOException | IllegalArgumentException e) {
                    config.clear();
                }
            }
        }
        if (roots.size() < 3) {
            roots = collectRoots();
        }
    }

    /** Folders/jars Rust reads the logo, font and forge texture from, highest priority first. */
    private List<String> collectRoots() {
        Set<String> found = new LinkedHashSet<>();
        File misc = new File(gameDir, config.getProperty("resourcePackPath", "resources"));
        if (misc.isDirectory()) {
            found.add(misc.getAbsolutePath());
        }
        for (String probe : new String[] {FORGE_TEXTURE, VANILLA_TEXTURE}) {
            String root = rootOf(probe);
            if (root != null) {
                found.add(root);
            }
        }
        return new ArrayList<>(found);
    }

    private static String rootOf(String resource) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        URL url = loader == null ? null : loader.getResource(resource);
        if (url == null) {
            url = LoadingScreen.class.getClassLoader().getResource(resource);
        }
        if (url == null) {
            return null;
        }
        try {
            String spec = url.toString();
            if (spec.startsWith("jar:")) {
                return new File(URI.create(spec.substring(4, spec.indexOf("!/")))).getAbsolutePath();
            }
            if (spec.startsWith("file:")) {
                File file = new File(url.toURI());
                for (int i = resource.split("/").length; i > 0; i--) {
                    file = file.getParentFile();
                }
                return file.getAbsolutePath();
            }
        } catch (Exception e) {
            // Unresolvable source: the native side draws without that asset.
        }
        return null;
    }

    private String snapshot() {
        StringBuilder out = new StringBuilder(512);
        for (String root : roots) {
            out.append("root\t").append(escape(root)).append('\n');
        }
        for (String key : new String[] {"background", "font", "barBorder", "bar", "barBackground",
                "memoryGood", "memoryWarn", "memoryLow"}) {
            String value = config.getProperty(key);
            if (value != null) {
                try {
                    out.append("cfg\t").append(key).append('\t').append(Integer.decode(value.trim())).append('\n');
                } catch (NumberFormatException ignored) {
                    // Forge would fail here; fall back to the default instead.
                }
            }
        }
        cfgInt(out, "logoOffset");
        cfgFlag(out, "rotate", "false");
        cfgFlag(out, "showMemory", "true");
        for (String key : new String[] {"fontTexture", "forgeTexture"}) {
            String value = config.getProperty(key);
            if (value != null) {
                out.append("cfg\t").append(key).append('\t').append(escape(value)).append('\n');
            }
        }
        appendBars(out);
        Runtime runtime = Runtime.getRuntime();
        long total = runtime.totalMemory() >> 20;
        out.append("mem\t").append(total - (runtime.freeMemory() >> 20)).append('\t').append(total)
                .append('\t').append(runtime.maxMemory() >> 20).append('\n');
        String text = warning;
        String ask = prompt;
        if (text != null && ask != null) {
            out.append("warn\t").append(escape(text)).append('\t').append(escape(ask)).append('\n');
        }
        return out.toString();
    }

    private void cfgInt(StringBuilder out, String key) {
        String value = config.getProperty(key);
        if (value != null) {
            try {
                out.append("cfg\t").append(key).append('\t').append(Integer.decode(value.trim())).append('\n');
            } catch (NumberFormatException ignored) {
                // default
            }
        }
    }

    private void cfgFlag(StringBuilder out, String key, String def) {
        out.append("cfg\t").append(key).append('\t')
                .append(Boolean.parseBoolean(config.getProperty(key, def)) ? '1' : '0').append('\n');
    }

    /** {@code SplashProgress}' bar selection: the first bar, then the last two. */
    private static void appendBars(StringBuilder out) {
        synchronized (BARS) {
            int n = BARS.size();
            if (n >= 1) {
                appendBar(out, BARS.get(0));
            }
            if (n >= 3) {
                appendBar(out, BARS.get(n - 2));
            }
            if (n >= 2) {
                appendBar(out, BARS.get(n - 1));
            }
        }
    }

    private static void appendBar(StringBuilder out, Bar bar) {
        out.append("bar\t").append(escape(String.valueOf(bar.title))).append('\t')
                .append(escape(String.valueOf(bar.message))).append('\t')
                .append(bar.step).append('\t').append(bar.steps).append('\n');
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n").replace("\t", " ");
    }
}
