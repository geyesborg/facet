/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;

/**
 * Frame pacing and memory figures for the Java renderer (the counterpart of
 * {@code performance.rs}): game fps with frame-time p50/p95/p99, presents per
 * second with their interval percentiles, the renderer's own CPU time per
 * presented frame, heap use, the client thread's allocation rate and GC time.
 *
 * <p>Percentiles come from a log-scale histogram (16 buckets per power of two,
 * about 4 % resolution): recording a frame is two array increments, nothing
 * allocates, and a window costs the same whatever the frame rate.
 *
 * <p>The window title carries the last second (fps, 1 % low, frame-time
 * percentiles, presents per second, heap), like the Rust debug window's title
 * did; one fuller summary line goes to the log every ten seconds.
 */
public final class JavaPerf {
    private static final long WINDOW_NANOS = 10_000_000_000L;
    private static final int SUB_BUCKETS = 16;
    private static final int BUCKETS = 64 * SUB_BUCKETS;

    /** One distribution of durations in nanoseconds. */
    private static final class Histogram {
        final int[] counts = new int[BUCKETS];
        long samples;
        long sum;
        long max;

        void add(long nanos) {
            if (nanos <= 0) {
                return;
            }
            int top = 63 - Long.numberOfLeadingZeros(nanos);
            int sub = top < 4 ? 0 : (int) (nanos >>> (top - 4)) & (SUB_BUCKETS - 1);
            counts[top * SUB_BUCKETS + sub]++;
            samples++;
            sum += nanos;
            max = Math.max(max, nanos);
        }

        /** The {@code q} quantile (0..1) in milliseconds: the upper edge of its bucket. */
        double quantileMs(double q) {
            if (samples == 0) {
                return 0.0;
            }
            long wanted = (long) Math.ceil(samples * q);
            long seen = 0;
            for (int i = 0; i < BUCKETS; i++) {
                seen += counts[i];
                if (seen >= wanted) {
                    int top = i / SUB_BUCKETS;
                    int sub = i % SUB_BUCKETS;
                    long upper = top < 4 ? 1L << (top + 1) : (1L << top) + ((long) (sub + 1) << (top - 4));
                    return Math.min(upper, max) / 1e6;
                }
            }
            return max / 1e6;
        }

        void reset() {
            java.util.Arrays.fill(counts, 0);
            samples = 0;
            sum = 0;
            max = 0;
        }
    }

    private static final long TITLE_NANOS = 1_000_000_000L;
    private static final Histogram FRAMES = new Histogram();
    private static final Histogram PRESENTS = new Histogram();
    private static final Histogram RENDER = new Histogram();
    /** The title's own one-second window. */
    private static final Histogram TITLE_FRAMES = new Histogram();
    private static final Histogram TITLE_PRESENTS = new Histogram();
    private static final Histogram TITLE_LATENCY = new Histogram();
    /** Frame start (input sampled, render begins) to present, 10 s window. */
    private static final Histogram LATENCY = new Histogram();
    private static long frameStartNanos;

    /** The pacer started rendering a frame that will be presented. */
    public static void frameStarted(long nanos) {
        frameStartNanos = nanos;
    }
    private static int titlePresents;
    private static long titleStartNanos;
    /** The window title before the figures were appended, and the last title written. */
    private static String baseTitle;
    private static String writtenTitle;
    private static long lastFrameNanos;
    private static long lastPresentNanos;
    private static long windowStartNanos;
    private static long windowAllocated = -1;
    private static long windowGcCount;
    private static long windowGcMillis;
    private static boolean allocationUnsupported;

    private JavaPerf() {
    }

    /** Once per game frame (the probe's swap), presented or not. */
    static void frame() {
        long now = System.nanoTime();
        if (lastFrameNanos != 0) {
            // A stall longer than a second (world load, a paused debugger) is
            // not a frame time: it would only flatten every percentile.
            long interval = now - lastFrameNanos;
            if (interval < 1_000_000_000L) {
                FRAMES.add(interval);
                TITLE_FRAMES.add(interval);
            }
        }
        lastFrameNanos = now;
        if (clickHandledNanos != 0) {
            clickFrames++;
        }
        if (windowStartNanos == 0) {
            windowStartNanos = now;
            snapshotCounters();
        } else if (now - windowStartNanos >= WINDOW_NANOS) {
            report(now);
        }
        if (titleStartNanos == 0) {
            titleStartNanos = now;
        } else if (now - titleStartNanos >= TITLE_NANOS) {
            title(now);
        }
    }

    /** Once a second: the figures into the window title, after the game's own. */
    private static void title(long now) {
        double seconds = (now - titleStartNanos) / 1e9;
        double low = TITLE_FRAMES.quantileMs(0.99);
        Runtime runtime = Runtime.getRuntime();
        // "fps" is frames shown: presents per second. The frame cost (render
        // start to present, p50) says what the renderer could do if nothing
        // capped it; the loop rate is how often the game loop spins, mostly
        // without rendering, and is not a frame rate.
        double cost = TITLE_LATENCY.quantileMs(0.50);
        String figures = String.format(Locale.ROOT,
                "%.0f fps | interval ms p50/p90/p95 %.2f/%.2f/%.2f | latency ms p50/p90/p95 %.2f/%.2f/%.2f"
                        + " | frame cost %.2f ms (~%.0f fps uncapped) | loop %.0f/s | heap %d/%d MiB",
                titlePresents / seconds, TITLE_PRESENTS.quantileMs(0.50),
                TITLE_PRESENTS.quantileMs(0.90), TITLE_PRESENTS.quantileMs(0.95), cost,
                TITLE_LATENCY.quantileMs(0.90), TITLE_LATENCY.quantileMs(0.95), cost,
                cost > 0 ? 1000.0 / cost : 0.0, TITLE_FRAMES.samples / seconds,
                (runtime.totalMemory() - runtime.freeMemory()) >> 20, runtime.maxMemory() >> 20);
        TITLE_PRESENTS.reset();
        TITLE_LATENCY.reset();
        TITLE_FRAMES.reset();
        titlePresents = 0;
        titleStartNanos = now;
        try {
            // Whatever the game or a mod set is kept in front: a title that is
            // not the one written here last is a new base.
            String current = org.lwjgl.opengl.Display.getTitle();
            if (baseTitle == null || current != null && !current.equals(writtenTitle)) {
                baseTitle = current == null ? "" : current;
            }
            writtenTitle = baseTitle + " | " + figures;
            org.lwjgl.opengl.Display.setTitle(writtenTitle);
        } catch (Throwable unavailable) {
            // No title to write to: the log line still carries the figures.
        }
    }

    private static long clickHandledNanos;
    private static long clickEventNanos;
    private static int clickFrames;
    private static int clickBudget = 60;
    // First-use work counters at the click, to attribute a slow one.
    private static long clickClasses;
    private static int clickTextures;
    private static long clickTextureNanos;
    private static int clickPipelines;
    private static long clickPipelineNanos;

    /** A screen is handling a mouse press (client thread). {@code eventNanos}
     * is the input event's own timestamp. The first 60 clicks are logged. */
    public static void click(long eventNanos) {
        if (clickHandledNanos == 0) {
            clickHandledNanos = System.nanoTime();
            clickEventNanos = eventNanos;
            clickFrames = 0;
            clickClasses = ManagementFactory.getClassLoadingMXBean().getTotalLoadedClassCount();
            clickTextures = com.rustvulkan.javagpu.Warmup.coldTextures;
            clickTextureNanos = com.rustvulkan.javagpu.Warmup.coldTextureNanos;
            clickPipelines = com.rustvulkan.javagpu.Warmup.coldPipelines;
            clickPipelineNanos = com.rustvulkan.javagpu.Warmup.coldPipelineNanos;
        }
    }

    /** Where a presented frame's client-thread time goes: acquiring the
     * surface image, recording (uploads and command encoding), submitting,
     * presenting. On a software adapter the last two are the rasterizer. */
    private static final long[] PHASE_NANOS = new long[6];

    private static int sleeps;
    private static long oversleepNanos;
    private static long oversleepMax;

    /** The frame pacer's sleep between frames; false when it could not sleep. */
    public static boolean idle(long nanos) {
        return PreciseSleep.sleep(nanos);
    }

    public static void overslept(long nanos) {
        sleeps++;
        oversleepNanos += Math.max(0, nanos);
        oversleepMax = Math.max(oversleepMax, nanos);
    }

    private static int surfaceWidth;
    private static int surfaceHeight;

    /** The size frames are rendered at, for the summary line. */
    static void surface(int width, int height) {
        surfaceWidth = width;
        surfaceHeight = height;
    }

    public static void phase(int index, long nanos) {
        PHASE_NANOS[index] += nanos;
    }

    /** A frame was presented; {@code renderNanos} is the client-thread time
     * the renderer spent recording, submitting and presenting it. */
    static void presented(long renderNanos) {
        long now = System.nanoTime();
        if (lastPresentNanos != 0 && now - lastPresentNanos < 1_000_000_000L) {
            PRESENTS.add(now - lastPresentNanos);
            TITLE_PRESENTS.add(now - lastPresentNanos);
        }
        if (frameStartNanos != 0) {
            LATENCY.add(now - frameStartNanos);
            TITLE_LATENCY.add(now - frameStartNanos);
            frameStartNanos = 0;
        }
        lastPresentNanos = now;
        titlePresents++;
        if (clickHandledNanos != 0) {
            // Click latency: from the screen handling the press to this
            // present returning. "queued" is how long the event had waited
            // before it was handled, when the event clock is comparable.
            long handled = clickHandledNanos;
            clickHandledNanos = 0;
            if (clickBudget > 0) {
                clickBudget--;
                long queued = handled - clickEventNanos;
                System.err.println("[rustvulkan] click: handled-to-present "
                        + String.format(Locale.ROOT, "%.1f", (now - handled) / 1e6) + " ms, queued "
                        + (queued >= 0 && queued < 5_000_000_000L
                                ? String.format(Locale.ROOT, "%.1f ms", queued / 1e6) : "n/a")
                        + ", frames between " + clickFrames + ", render cpu "
                        + String.format(Locale.ROOT, "%.1f", renderNanos / 1e6) + " ms; first-use: classes "
                        + (ManagementFactory.getClassLoadingMXBean().getTotalLoadedClassCount() - clickClasses)
                        + ", textures " + (com.rustvulkan.javagpu.Warmup.coldTextures - clickTextures) + " ("
                        + String.format(Locale.ROOT, "%.1f",
                                (com.rustvulkan.javagpu.Warmup.coldTextureNanos - clickTextureNanos) / 1e6)
                        + " ms), pipelines " + (com.rustvulkan.javagpu.Warmup.coldPipelines - clickPipelines)
                        + " (" + String.format(Locale.ROOT, "%.1f",
                                (com.rustvulkan.javagpu.Warmup.coldPipelineNanos - clickPipelineNanos) / 1e6)
                        + " ms)");
            }
        }
        RENDER.add(renderNanos);
    }

    private static long threadAllocated() {
        if (allocationUnsupported) {
            return -1;
        }
        try {
            if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean) {
                return bean.getCurrentThreadAllocatedBytes();
            }
        } catch (Throwable unsupported) {
            // falls through
        }
        allocationUnsupported = true;
        return -1;
    }

    private static void snapshotCounters() {
        windowAllocated = threadAllocated();
        long count = 0;
        long millis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(0, gc.getCollectionCount());
            millis += Math.max(0, gc.getCollectionTime());
        }
        windowGcCount = count;
        windowGcMillis = millis;
    }

    private static void report(long now) {
        double seconds = (now - windowStartNanos) / 1e9;
        long allocatedBefore = windowAllocated;
        long gcCountBefore = windowGcCount;
        long gcMillisBefore = windowGcMillis;
        snapshotCounters();
        Runtime runtime = Runtime.getRuntime();
        long used = (runtime.totalMemory() - runtime.freeMemory()) >> 20;
        long committed = runtime.totalMemory() >> 20;
        long max = runtime.maxMemory() >> 20;
        String allocation = windowAllocated < 0 || allocatedBefore < 0 ? "n/a"
                : String.format(Locale.ROOT, "%.1f", (windowAllocated - allocatedBefore) / 1048576.0 / seconds);
        double fps = FRAMES.samples / seconds;
        double low = FRAMES.quantileMs(0.99);
        String frames = String.format(Locale.ROOT, "loop %.0f/s", fps);
        String presents = String.format(Locale.ROOT,
                "%.0f fps shown, interval ms p50/p90/p95/p99/max %.2f/%.2f/%.2f/%.2f/%.2f,"
                        + " latency ms p50/p90/p95/p99 %.2f/%.2f/%.2f/%.2f, render cpu ms p50/p95/p99 %.2f/%.2f/%.2f",
                PRESENTS.samples / seconds, PRESENTS.quantileMs(0.50), PRESENTS.quantileMs(0.90),
                PRESENTS.quantileMs(0.95), PRESENTS.quantileMs(0.99), PRESENTS.max / 1e6,
                LATENCY.quantileMs(0.50), LATENCY.quantileMs(0.90), LATENCY.quantileMs(0.95),
                LATENCY.quantileMs(0.99), RENDER.quantileMs(0.50), RENDER.quantileMs(0.95),
                RENDER.quantileMs(0.99));
        LATENCY.reset();
        String memory = String.format(Locale.ROOT,
                "heap used/committed/max %d/%d/%d MiB, client-thread alloc %s MiB/s, gc %d runs %d ms",
                used, committed, max, allocation, windowGcCount - gcCountBefore, windowGcMillis - gcMillisBefore);
        // One line per window: a periodic summary, bounded whatever the frame rate.
        long presented = Math.max(1, PRESENTS.samples + 1);
        String phases = String.format(Locale.ROOT, "%dx%d, acquire/record/submit/present ms avg %.2f/%.2f/%.2f/%.2f",
                surfaceWidth, surfaceHeight,
                PHASE_NANOS[0] / 1e6 / presented, PHASE_NANOS[1] / 1e6 / presented,
                PHASE_NANOS[2] / 1e6 / presented, PHASE_NANOS[3] / 1e6 / presented);
        if (sleeps > 0) {
            phases += String.format(Locale.ROOT, ", sleeps %d oversleep ms avg/max %.3f/%.3f", sleeps,
                    oversleepNanos / 1e6 / sleeps, oversleepMax / 1e6);
            sleeps = 0;
            oversleepNanos = 0;
            oversleepMax = 0;
        }
        phases += String.format(Locale.ROOT, ", terrain list %.3f", PHASE_NANOS[5] / 1e6 / presented);
        if (PHASE_NANOS[4] != 0) {
            phases += String.format(Locale.ROOT, ", pending writes %.2f", PHASE_NANOS[4] / 1e6 / presented);
        }
        java.util.Arrays.fill(PHASE_NANOS, 0);
        System.err.println("[rustvulkan] perf " + String.format(Locale.ROOT, "%.0f", seconds) + "s: " + frames + "; "
                + presents + ", " + phases + "; " + memory);
        FRAMES.reset();
        PRESENTS.reset();
        RENDER.reset();
        windowStartNanos = now;
        LoadWarmup.save();
    }
}
