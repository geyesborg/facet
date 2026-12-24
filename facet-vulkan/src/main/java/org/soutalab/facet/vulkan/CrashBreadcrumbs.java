package org.soutalab.facet.vulkan;

/**
 * The last few renderer operations before a device loss, kept as numbers so the ring costs almost nothing and can stay
 * on for every session.
 * <p>
 * A RADV GPUVM fault reports an address and nothing else; the log around it carries whatever diagnostic lines happened
 * to print, which in the measured case were a texture dump and a loading-bar quad rather than the faulting call. This
 * ring records each operation as a code and up to four numbers. Window begins record their attachment views,
 * extent and formats. Formatting happens when the device is lost, with a write-through record for window begins.
 */
public final class CrashBreadcrumbs {
    /** {@code -Dfacet.vulkan.crashBreadcrumbs=false} turns the ring off; it is on by default. */
    private static final boolean ENABLED = crashBreadcrumbsEnabled(
            System.getProperty("facet.vulkan.crashBreadcrumbs"),
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.vulkan.crashBreadcrumbs"));

    /**
     * Pure parse for {@link #ENABLED}: the direct {@code -Dfacet.vulkan.crashBreadcrumbs}
     * property wins over the {@code -Dfacet.debug.probes} token. This key was previously
     * read only through {@code FacetDebugFlags.probeString}, which searches the probes
     * token list and never the direct property, so the documented
     * {@code -Dfacet.vulkan.crashBreadcrumbs=false} kill switch was silently ignored and
     * the ring could not be turned off. The key is now registered in
     * {@code FacetDebugFlags.REGISTERED_PROPERTIES} and read directly here, following the
     * vsync/asyncCompute precedents; the probes-token spelling stays as a fallback so
     * existing leg args keep working. The value resolves through the shared
     * {@code DebugProps} grammar with an on default: {@code false} (any case,
     * ASCII-padded) and {@code 0} disable, while absent, {@code true}/{@code 1} and
     * unrecognised values leave the ring on exactly as before.
     */
    static boolean crashBreadcrumbsEnabled(String directValue, String probeValue) {
        return org.soutalab.facet.core.DebugProps.parse(directValue != null ? directValue : probeValue, true);
    }

    private static final int CAPACITY = 128;
    private static final int[] CODES = new int[CAPACITY];
    private static final long[] FIRST = new long[CAPACITY];
    private static final long[] SECOND = new long[CAPACITY];
    /**
     * The third number, written by {@link #note3} and {@link #note4}. {@link #describe} reads it only
     * for codes that record it.
     */
    private static final long[] THIRD = new long[CAPACITY];
    /**
     * The fourth number, for the one code that needs it ({@link #WINDOW_PASS}'s attachment signature). Only
     * {@link #note4} writes it, on the same terms as {@link #THIRD}: a slot held by a note that records fewer
     * numbers keeps a stale value here, and {@link #describe} reads it only for {@link #WINDOW_PASS}.
     */
    private static final long[] FOURTH = new long[CAPACITY];
    private static int cursor;
    private static boolean dumped;

    /** Operation codes; the dump names them, so the numbers stay readable in a log. */
    public static final int WINDOW = 1;
    public static final int TERRAIN_PASS = 2;
    public static final int CHAIN_PAIR = 3;
    public static final int TEXTURE_UPLOAD = 4;
    public static final int RAW_WRITE = 5;
    public static final int PRESENT = 6;
    public static final int COALESCED_COPY = 7;
    public static final int FRAMEBUFFER_BIND = 8;
    /** A window's begin: color view, depth view, packed extent and attachment formats. */
    public static final int WINDOW_PASS = 9;
    /** A graphics pipeline was created: its generation number, its handle, and its render pass. */
    public static final int PIPELINE_CREATE = 12;
    /** A model display list was replayed natively: the list, the texture it samples, and its state key. */
    public static final int MODEL_REPLAY = 13;
    /** An immediate group was queued for the window: its vertex format, its pipeline, and its target. */
    public static final int IMMEDIATE_GROUP = 14;
    /** A raw (mod-created) framebuffer was registered: its identity, its colour texture, and its depth texture. */
    public static final int RAW_FBO = 15;
    /** A texture's deferred upload was submitted: the texture's GL name and the batch token that stands for the submit. */
    public static final int DEFERRED_UPLOAD = 16;
    /**
     * A texture's patched-levels upload was submitted: the texture's GL name, the batch token, and the
     * texture's instance serial. One code per token-assignment site (item 529, instrument I2): every staging
     * wait is charged as "texture staging reuse", so without the site the record cannot say which submit the
     * waited-on token actually came from.
     */
    public static final int DEFERRED_UPLOAD_PATCHED_LEVELS = 17;
    /** A texture's layout transition was submitted - it reads no staging: GL name, token, and instance serial. */
    public static final int DEFERRED_TRANSITION = 18;
    /** A texture's single-level upload was submitted: GL name, token, and instance serial. */
    public static final int DEFERRED_UPLOAD_LEVEL = 19;
    /** A texture's level copy with its mip chain was submitted: GL name, token, and instance serial. */
    public static final int DEFERRED_UPLOAD_IMAGE = 20;
    /**
     * A deferred batch was submitted to the queue: the context generation and the batch serial packed into the
     * first number, the batch's timeline value, and the composition packed into the third by
     * {@link #packBatchComposition} (item 529, instrument I3).
     */
    public static final int BATCH_SUBMIT = 21;
    /**
     * A descriptor set was about to be bound by the immediate texture pipeline's draw: the set handle, the
     * set's generation (the allocation serial the pipeline stamps each allocation with), and the texture key
     * the set was handed out for - the key itself is view ^ texture generation, so the record names both the
     * set's lifetime and the texture generation it was written for (hs_err triage, pid14920: the faulting call
     * was vkCmdBindDescriptorSets, and the draw's only guards were "set is not 0" and "pipeline is not null" -
     * nothing recorded which generation of the set was bound).
     */
    public static final int DESCRIPTOR_BIND = 22;
    /**
     * A flush of pending immediate groups actually ran: which entrance opened it, how many groups it held,
     * and the target identity current at the flush. The entrance kinds are {@link #FLUSH_ENTRY_OTHER},
     * {@link #FLUSH_ENTRY_VANILLA_BIND} and {@link #FLUSH_ENTRY_RAW_REGISTER} - the hs_err cluster's two
     * measured entrances are a vanilla Framebuffer bind (TheBetweenLands' GeometryBuffer creating its FBO
     * mid-render) and a raw framebuffer registration (Xaero's ImprovedFramebuffer), and the per-site census
     * the backend already keeps is a run total, not a record next to the window that faulted.
     */
    public static final int FLUSH_ENTRY = 23;

    /** Flush entrance: a caller that is neither of the two named bind entrances. */
    public static final int FLUSH_ENTRY_OTHER = 0;
    /** Flush entrance: {@code bindFramebuffer} on the ordinary (vanilla / game) bind route. */
    public static final int FLUSH_ENTRY_VANILLA_BIND = 1;
    /** Flush entrance: a bind that arrived through {@code facet$registerRawFramebuffer}. */
    public static final int FLUSH_ENTRY_RAW_REGISTER = 2;

    /**
     * Packs a batch's composition for a {@link #BATCH_SUBMIT} note: the entry total, the frame-slot entries and
     * the semaphore-carrying entries, 21 bits each - a batch is bounded by what one flush gathers, far below
     * the field width.
     */
    public static long packBatchComposition(int total, int frameEntries, int semaphoreEntries) {
        return (total & 0x1fffffL) | ((frameEntries & 0x1fffffL) << 21) | ((semaphoreEntries & 0x1fffffL) << 42);
    }

    private CrashBreadcrumbs() {
    }

    /** {@return whether the ring is recording}, so a caller can skip reading fields it would only pass here. */
    public static boolean enabled() {
        return ENABLED;
    }

    /** Records one operation. No allocation and no formatting: three array writes. */
    public static void note(int code, long first, long second) {
        if (!ENABLED) {
            return;
        }
        int index = cursor % CAPACITY;
        CODES[index] = code;
        FIRST[index] = first;
        SECOND[index] = second;
        cursor++;
    }

    /**
     * Records one operation that needs three numbers. No allocation and no formatting: four array writes.
     * <p>
     * A second entry point rather than a third field on every note: the two-number notes are the ones on the hottest
     * paths (one per texture upload, one per coalesced copy) and they are most of what the ring holds.
     */
    public static void note3(int code, long first, long second, long third) {
        if (!ENABLED) {
            return;
        }
        int index = cursor % CAPACITY;
        CODES[index] = code;
        FIRST[index] = first;
        SECOND[index] = second;
        THIRD[index] = third;
        cursor++;
    }

    /** Records a window's color view, depth view, extent and packed attachment signature. */
    public static void note4(int code, long first, long second, long third, long fourth) {
        if (!ENABLED) {
            return;
        }
        int index = cursor % CAPACITY;
        CODES[index] = code;
        FIRST[index] = first;
        SECOND[index] = second;
        THIRD[index] = third;
        FOURTH[index] = fourth;
        cursor++;
        if (code == WINDOW_PASS) {
            facet$writeThroughWindowPass(first, second, third, fourth);
        }
    }

    // ---- the window-pass write-through (item 536, S3 tail IO-A) --------------------------------------------
    //
    // A native crash during begin rendering can kill the process before the ring is dumped, so the latest
    // window's views, extent and attachment signature are also kept in a file beside the game.
    //
    // A window is begun dozens of times a frame, and shader packs / raw FBOs can change the tuple several
    // times within one frame. Writing synchronously on every change put an open/write/close syscall set on
    // the render thread at an unbounded rate, so the render thread now only records the newest tuple as
    // pending (latest wins, coalescing a burst into one snapshot) and a dedicated daemon writer performs the
    // file write, at most once per interval. The pending snapshot is always written eventually: a tuple that
    // arrives inside the interval is not dropped, it is the trailing write the writer makes when the interval
    // elapses. The cost of the bound is staleness, not loss - the file can lag the newest tuple by less than
    // one interval (plus one write), the same lag the heartbeat below always accepted for the sequence
    // number. An unchanged tuple is refreshed at most once per interval as that heartbeat.

    /** Minimum spacing between window-pass write-through writes, and the unchanged-tuple heartbeat period. */
    private static final long WINDOW_PASS_WRITE_INTERVAL_NANOS = 250L * 1000L * 1000L;
    /**
     * How many window-pass notes between heartbeat clock reads. A window is begun dozens of times a
     * frame and the breadcrumb ring is on by default, so reading {@code nanoTime} on every unchanged
     * begin to test a 250 ms heartbeat puts dozens of clock reads a frame inside the write lock for a
     * condition that can fire at most four times a second. Sampling the clock on every sixteenth note
     * still checks several times a frame at that begin rate; the heartbeat write itself can lag at
     * most fifteen extra begins past the interval, and only the sequence number in the unchanged
     * tuple's line is that much staler. A changed tuple never waits for a sample: it queues its
     * pending write on the note that carries it, exactly as before.
     */
    private static final long WINDOW_PASS_HEARTBEAT_CLOCK_SAMPLE = 16L;

    /** Whether this note's sequence number is a heartbeat clock sample (see the sample constant). */
    static boolean windowPassHeartbeatClockSampleDue(long seq) {
        return (seq & (WINDOW_PASS_HEARTBEAT_CLOCK_SAMPLE - 1L)) == 0L;
    }
    private static final Object WINDOW_PASS_WRITE_LOCK = new Object();
    private static long windowPassSeq;
    private static boolean windowPassLineWritten;
    private static long windowPassWrittenFirst;
    private static long windowPassWrittenSecond;
    private static long windowPassWrittenThird;
    private static long windowPassWrittenFourth;
    private static long windowPassLastWriteNanos;
    /** The newest tuple waiting for the writer, guarded by {@link #WINDOW_PASS_WRITE_LOCK}. */
    private static boolean windowPassPending;
    private static long windowPassPendingSeq;
    private static long windowPassPendingFirst;
    private static long windowPassPendingSecond;
    private static long windowPassPendingThird;
    private static long windowPassPendingFourth;
    private static java.nio.file.Path windowPassPendingPath;
    private static Thread windowPassWriter;
    /** How many write-through writes the writer has performed; read by the contract test's frequency cap. */
    private static long windowPassWrites;
    /** Test hook: where the write-through line goes instead of beside the game. */
    static volatile java.nio.file.Path windowPassFileForTest;

    private static void facet$writeThroughWindowPass(long colorView, long depthView, long extentPacked,
            long formatAndCount) {
        synchronized (WINDOW_PASS_WRITE_LOCK) {
            windowPassSeq++;
            // Compare against the pending snapshot when one exists: it is newer than what is in the file.
            boolean haveKnown = windowPassPending || windowPassLineWritten;
            long knownFirst = windowPassPending ? windowPassPendingFirst : windowPassWrittenFirst;
            long knownSecond = windowPassPending ? windowPassPendingSecond : windowPassWrittenSecond;
            long knownThird = windowPassPending ? windowPassPendingThird : windowPassWrittenThird;
            long knownFourth = windowPassPending ? windowPassPendingFourth : windowPassWrittenFourth;
            boolean changed = !haveKnown
                    || colorView != knownFirst
                    || depthView != knownSecond
                    || extentPacked != knownThird
                    || formatAndCount != knownFourth;
            // The clock is read only where the heartbeat can actually queue a write: an unchanged
            // tuple (a changed one queues below regardless), a line already written, nothing pending,
            // and a sampled note - see WINDOW_PASS_HEARTBEAT_CLOCK_SAMPLE.
            boolean heartbeatDue = !changed && windowPassLineWritten && !windowPassPending
                    && windowPassHeartbeatClockSampleDue(windowPassSeq)
                    && System.nanoTime() - windowPassLastWriteNanos >= WINDOW_PASS_WRITE_INTERVAL_NANOS;
            if (!changed && !heartbeatDue) {
                return;
            }
            windowPassPendingSeq = windowPassSeq;
            windowPassPendingFirst = colorView;
            windowPassPendingSecond = depthView;
            windowPassPendingThird = extentPacked;
            windowPassPendingFourth = formatAndCount;
            windowPassPendingPath = windowPassFileForTest != null
                    ? windowPassFileForTest
                    : java.nio.file.Paths.get("facet-last-window-pass.log");
            windowPassPending = true;
            if (windowPassWriter == null) {
                windowPassWriter = new Thread(CrashBreadcrumbs::facet$windowPassWriterLoop,
                        "facet-crash-breadcrumb-writer");
                windowPassWriter.setDaemon(true);
                windowPassWriter.start();
            }
            WINDOW_PASS_WRITE_LOCK.notifyAll();
        }
    }

    /** The write-through writer: waits for a pending snapshot, enforces the interval, writes the newest one. */
    private static void facet$windowPassWriterLoop() {
        while (true) {
            long seq;
            long first;
            long second;
            long third;
            long fourth;
            java.nio.file.Path path;
            synchronized (WINDOW_PASS_WRITE_LOCK) {
                while (true) {
                    if (!windowPassPending) {
                        try {
                            WINDOW_PASS_WRITE_LOCK.wait();
                        } catch (InterruptedException ignored) {
                            // A diagnostic writer has nothing to clean up; keep waiting for work.
                        }
                        continue;
                    }
                    long remaining = windowPassLastWriteNanos == 0L ? 0L
                            : windowPassLastWriteNanos + WINDOW_PASS_WRITE_INTERVAL_NANOS - System.nanoTime();
                    if (remaining > 0L) {
                        try {
                            WINDOW_PASS_WRITE_LOCK.wait(remaining / 1000000L, (int) (remaining % 1000000L));
                        } catch (InterruptedException ignored) {
                            // Recompute the remaining interval on the next pass.
                        }
                        continue;
                    }
                    break;
                }
                seq = windowPassPendingSeq;
                first = windowPassPendingFirst;
                second = windowPassPendingSecond;
                third = windowPassPendingThird;
                fourth = windowPassPendingFourth;
                path = windowPassPendingPath;
                windowPassPending = false;
                windowPassLineWritten = true;
                windowPassWrittenFirst = first;
                windowPassWrittenSecond = second;
                windowPassWrittenThird = third;
                windowPassWrittenFourth = fourth;
                windowPassLastWriteNanos = System.nanoTime();
            }
            try {
                java.nio.file.Files.write(path, windowPassLine(seq, first, second, third, fourth)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (RuntimeException | java.io.IOException ignored) {
                // A diagnostic that cannot be written must not change how the pass is recorded.
            }
            synchronized (WINDOW_PASS_WRITE_LOCK) {
                windowPassWrites++;
            }
        }
    }

    /** Test hook: how many write-through writes have been performed since the last reset. */
    static long windowPassWriteCountForTest() {
        synchronized (WINDOW_PASS_WRITE_LOCK) {
            return windowPassWrites;
        }
    }

    /** Test hook: forgets the written/pending state so a test starts from a clean write-through slate. */
    static void resetWindowPassWriteThroughForTest() {
        synchronized (WINDOW_PASS_WRITE_LOCK) {
            windowPassSeq = 0L;
            windowPassLineWritten = false;
            windowPassWrittenFirst = 0L;
            windowPassWrittenSecond = 0L;
            windowPassWrittenThird = 0L;
            windowPassWrittenFourth = 0L;
            windowPassLastWriteNanos = 0L;
            windowPassPending = false;
            windowPassWrites = 0L;
        }
    }

    /** Package-private for the format pin in {@code CrashBreadcrumbsTest}, like {@link #describe}. */
    static String windowPassLine(long seq, long colorView, long depthView, long extentPacked,
            long formatAndCount) {
        return "facet last window-pass seq=" + seq
                + windowPassArguments(colorView, depthView, extentPacked, formatAndCount) + "\n";
    }

    private static String windowPassArguments(long colorView, long depthView, long extent, long formatAndCount) {
        return " colorView=0x" + Long.toHexString(colorView)
                + " depthView=0x" + Long.toHexString(depthView)
                + " extent=" + (extent >>> 32) + "x" + (extent & 0xffffffffL)
                + " colorFormat=" + Lane2ImmediateRecorder.facet$targetColorFormat(formatAndCount)
                + " colorCount=" + Lane2ImmediateRecorder.facet$targetColorCount(formatAndCount)
                + " depthFormat=" + Lane2ImmediateRecorder.facet$targetDepthFormat(formatAndCount);
    }

    /** Prints the ring once, oldest first, naming each operation; the first device loss is the one that matters. */
    public static void dump(String trigger) {
        dump(trigger, null);
    }

    /**
     * The same dump with a context section the caller composes (item 529, instruments I6/I7): the losing
     * context's generation and whatever state lines it hands over, printed ahead of the operations so the ring
     * is read against them. This class still knows no context - it prints the lines it is given, verbatim.
     */
    public static void dump(String trigger, String contextReport) {
        if (!ENABLED || dumped) {
            return;
        }
        dumped = true;
        int count = Math.min(cursor, CAPACITY);
        System.out.println("[Facet] FACET_CRASH_BREADCRUMBS trigger=" + trigger + " count=" + count
                + " (renderer operations before the device loss, oldest first)");
        StringBuilder report = new StringBuilder(2048);
        report.append("Facet device loss\n");
        report.append("trigger: ").append(trigger).append('\n');
        report.append("A device loss cannot be recovered in this process: the renderer stops issuing work and the\n");
        report.append("window keeps showing whatever was last presented (the tester's black screen). These are the\n");
        report.append("renderer operations recorded before the loss, oldest first.\n\n");
        if (contextReport != null) {
            for (String line : contextReport.split("\n")) {
                System.out.println("[Facet] FACET_CRASH_CONTEXT " + line);
            }
            report.append("Context at the loss:\n").append(contextReport).append("\n\n");
        }
        for (int i = 0; i < count; i++) {
            int index = Math.floorMod(cursor - count + i, CAPACITY);
            String line = describe(CODES[index], FIRST[index], SECOND[index], THIRD[index], FOURTH[index]);
            System.out.println("[Facet] FACET_CRUMB #" + i + " " + line);
            report.append('#').append(i).append(' ').append(line).append('\n');
        }
        // Written beside the game (the working directory is the instance's minecraft/) so a tester's black screen comes
        // with a file to attach, instead of a log they have to search for the crumbs in.
        try {
            java.nio.file.Path path = java.nio.file.Paths.get("facet-device-lost.log");
            java.nio.file.Files.write(path, report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            System.out.println("[Facet] FACET_CRASH_BREADCRUMBS wrote " + path.toAbsolutePath());
        } catch (RuntimeException | java.io.IOException ignored) {
            // A report that cannot be written must not change how the loss is handled.
        }
    }

    /** Package-private for the format pin in {@code CrashBreadcrumbsTest}, like the limiter's test hooks. */
    static String describe(int code, long first, long second, long third) {
        return describe(code, first, second, third, 0L);
    }

    /** The five-number form: only {@link #WINDOW_PASS} reads the fourth number (its framebuffer generation). */
    static String describe(int code, long first, long second, long third, long fourth) {
        switch (code) {
            case WINDOW:
                return "window target=0x" + Long.toHexString(first) + " groups=" + second;
            case TERRAIN_PASS:
                return "terrain-pass frame=" + first;
            case CHAIN_PAIR:
                return "chain-pair identity=0x" + Long.toHexString(first);
            case TEXTURE_UPLOAD:
                return "texture-upload gl=" + first + " extent=" + (second >>> 32) + "x" + (second & 0xffffffffL);
            case RAW_WRITE:
                return "raw-write texture=" + first + " serial=" + second;
            case PRESENT:
                return "present frame=" + first + " presented=" + second;
            case COALESCED_COPY:
                return "coalesced-copy texture=" + first + " mirrors=" + second;
            case FRAMEBUFFER_BIND:
                return "framebuffer-bind identity=0x" + Long.toHexString(first) + " main=" + (second != 0L);
            case WINDOW_PASS:
                return "window-pass" + windowPassArguments(first, second, third, fourth);
            case DESCRIPTOR_BIND:
                return "descriptor-bind set=0x" + Long.toHexString(first)
                        + " setGen=" + second + " textureKey=0x" + Long.toHexString(third);
            case FLUSH_ENTRY:
                return "flush-entry kind=" + flushEntryKindName(first)
                        + " groups=" + second + " target=0x" + Long.toHexString(third);
            case PIPELINE_CREATE:
                return "pipeline-create generation=" + first + " pipeline=0x" + Long.toHexString(second)
                        + " renderPass=0x" + Long.toHexString(third);
            case MODEL_REPLAY:
                return "model-replay list=" + first + " texture=" + second + " key=0x" + Long.toHexString(third);
            case IMMEDIATE_GROUP:
                return "immediate-group format=" + first + " pipeline=0x" + Long.toHexString(second)
                        + " target=0x" + Long.toHexString(third);
            case RAW_FBO:
                return "raw-fbo identity=0x" + Long.toHexString(first) + " color=" + second + " depth=" + third;
            case DEFERRED_UPLOAD:
                return "deferred-upload texture=" + first + " token=" + second
                        + " serial=" + third;
            case DEFERRED_UPLOAD_PATCHED_LEVELS:
                return "deferred-upload-patched-levels texture=" + first + " token=" + second
                        + " serial=" + third;
            case DEFERRED_TRANSITION:
                return "deferred-transition texture=" + first + " token=" + second
                        + " serial=" + third;
            case DEFERRED_UPLOAD_LEVEL:
                return "deferred-upload-level texture=" + first + " token=" + second
                        + " serial=" + third;
            case DEFERRED_UPLOAD_IMAGE:
                return "deferred-upload-image texture=" + first + " token=" + second
                        + " serial=" + third;
            case BATCH_SUBMIT: {
                long total = third & 0x1fffffL;
                long frameEntries = (third >>> 21) & 0x1fffffL;
                long semaphoreEntries = (third >>> 42) & 0x1fffffL;
                return "batch-submit gen=" + (first >>> 32) + " batch=" + (first & 0xffffffffL)
                        + " timeline=" + second
                        + " entries=" + total + " frame=" + frameEntries + " deferred=" + (total - frameEntries)
                        + " semaphoreSets=" + semaphoreEntries;
            }
            default:
                return "op=" + code + " a=" + first + " b=" + second;
        }
    }

    /** Names a {@link #FLUSH_ENTRY} kind for the dump; an unknown kind prints as its number. */
    private static String flushEntryKindName(long kind) {
        if (kind == FLUSH_ENTRY_VANILLA_BIND) {
            return "vanilla-bind";
        }
        if (kind == FLUSH_ENTRY_RAW_REGISTER) {
            return "raw-register";
        }
        if (kind == FLUSH_ENTRY_OTHER) {
            return "other";
        }
        return "kind-" + kind;
    }
}
