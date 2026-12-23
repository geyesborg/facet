package org.soutalab.facet.vulkan.shader;

import java.nio.ByteBuffer;

/**
 * Compiles a lowered mod program stage (Vulkan GLSL 450 from {@link ModGlslTranslator}) to SPIR-V in process, with
 * LWJGL's shaderc binding, when that binding and its native library are present.
 * <p>
 * The binding is not part of Cleanroom's LWJGL stack and is not bundled yet (a distribution decision), so this class
 * never references it until {@link #available()} has loaded it: a run without it reports why and keeps refusing the
 * program's batches, instead of failing at class load. The binding was proven to run inside the game on 2026-10-19
 * (the deleted shaderpack frontend, `5c1990ee8`), which is also where the two traps below were measured.
 */
public final class ModShaderCompiler {
    private static String unavailableReason = "not checked";
    private static Boolean available;

    /**
     * glslang parses by recursion; on a game thread with the default stack a large program ran out of stack space
     * (measured on 2026-10-19 with a shaderpack's terrain program), so compilations get a thread with a large stack.
     */
    private static final long COMPILE_STACK_BYTES = 16L * 1024L * 1024L;

    /** The default for {@link #compileTimeoutMs()}. */
    private static final long DEFAULT_COMPILE_TIMEOUT_MS = 30_000L;

    /**
     * The longest one compile may hold its caller. glslang/shaderc has no internal deadline, so a pathological
     * mod shader could otherwise park the calling (render) thread forever and take the worker and its shaderc
     * handles with it (audit-gl-deep G3). A healthy compile of even a large program is seconds; thirty seconds
     * separates "slow" from "stuck" with room to spare. {@code -Dfacet.shaderc.timeoutMs=<n>} overrides, and a
     * value of 0 or less disables the deadline (the pre-fix behaviour, kept as a debugging escape hatch).
     * The property is read per compile, not once at class load, so a test (or a live tuning session) can
     * change it without restarting the process.
     * <p>
     * The deadline refuses the program for <em>this</em> attempt only; it no longer discards the work. A
     * compile that outlives its deadline keeps running on its abandoned worker, and when it does finish,
     * its result is harvested into the {@link SpirvDiskCache} (see the timeout branch of
     * {@link #compileWithShaderc(String, int, String, java.util.function.Consumer)}), so the next attempt
     * at the same stage - a retry later in the run, or the next launch - is a cache hit instead of a
     * second full-price compile that times out identically. Before the harvest, a stage whose honest
     * compile time exceeded the deadline could never be compiled at all, on any run, ever: measured with
     * ComplementaryReimagined_r5.9.3 on an RX 6400 (G4REMEASURE-2026-12-07), three fragment compiles of
     * ~104k chars each burned the full 30 s and left the pack's startup unable to finish inside its
     * window, with nothing cached to show for the time.
     */
    private static long compileTimeoutMs() {
        return shadercWaitMs(System.getProperty("facet.shaderc.timeoutMs"), DEFAULT_COMPILE_TIMEOUT_MS);
    }

    /**
     * Resolves one shaderc wait knob ({@code facet.shaderc.timeoutMs} /
     * {@code facet.shaderc.slotWaitMs}) through the tree's numeric-knob grammar:
     * {@link Long#getLong}'s decode grammar with surrounding ASCII whitespace
     * ignored, so a padded {@code " 0 "} from a launcher or config is the value
     * asked for (deadline disabled / instant refusal) instead of silently
     * resolving to the default. Unset and unrecognised values keep the key's
     * default; no clamping is added, so 0 and negative values keep the
     * meanings the call sites document. Pure and package-private so the
     * contract test can drive it.
     */
    static long shadercWaitMs(String raw, long defaultValue) {
        return org.soutalab.facet.core.DebugProps.parseLong(raw, defaultValue);
    }

    /**
     * A compile that did not finish within {@link #compileTimeoutMs()}. A distinct type so a caller can
     * tell "this stage is slow" (a later attempt may hit the harvested cache entry) from "this stage is
     * broken" (shaderc rejected it), which the pre-harvest code lumped into one IllegalStateException.
     */
    public static final class ShadercTimeoutException extends IllegalStateException {
        private ShadercTimeoutException(String message) {
            super(message);
        }
    }

    /**
     * Every compile slot stayed busy for the whole slot wait, so this compile was
     * refused. A distinct type so a caller can tell "the compiler pool is saturated"
     * (transient; a later attempt may succeed, especially once an abandoned worker
     * finishes and its result is harvested) from "this stage is broken" (shaderc
     * rejected it). Before the slot wait existed, saturation refused instantly and
     * the refusal propagated out of the pack compiler, failing the whole pack
     * (LEG492B-COMP-COLD-2026-12-07: three timed-out giant compiles held all four
     * slots, the next program was refused, and the pack went COMPILE_FAILED even
     * though nothing was wrong with that program).
     */
    public static final class ShadercConcurrencyRefusalException extends IllegalStateException {
        private ShadercConcurrencyRefusalException(String message) {
            super(message);
        }
    }

    /**
     * How long a compile may wait for a free slot before it is refused with a
     * {@link ShadercConcurrencyRefusalException}. Saturation at pack cold start is
     * normally transient - a slot frees when any live or abandoned worker finishes -
     * so refusing instantly turned a queueing delay into a pack failure. The wait is
     * bounded so a pool wedged by truly stuck compiles still refuses instead of
     * parking the caller forever. {@code -Dfacet.shaderc.slotWaitMs=<n>} overrides;
     * 0 restores the pre-wait instant refusal.
     */
    private static long slotWaitMs() {
        return shadercWaitMs(System.getProperty("facet.shaderc.slotWaitMs"), 120_000L);
    }

    /**
     * Compiles in flight at once. Each worker carries a 16 MB stack reservation and its own shaderc compiler, and
     * nothing bounded how many a burst of program links could start. Over the limit a caller now waits for a
     * slot, bounded by {@link #slotWaitMs()}: the original shape refused at once, and once abandoned workers
     * began holding their slots until they truly finished (the 2026-12-07 slot-holding fix), that instant
     * refusal propagated out of the pack compiler and failed the whole pack (leg492b:
     * {@code FACET_PACK_STATE ... to=COMPILE_FAILED} at 08:54:41) even though the contention was transient.
     * A bounded wait degrades to a slow compile; only a wait that outlives the bound is refused, as a
     * {@link ShadercConcurrencyRefusalException} - a distinct, retryable refusal - never as a hard failure.
     * <p>
     * {@code -Dfacet.shaderc.maxConcurrent=<n>} overrides, like its direct-read siblings
     * {@link #compileTimeoutMs()} and {@link #slotWaitMs()}: this cap used to be read only through
     * {@code FacetDebugFlags.probeInt}, which searches the {@code facet.debug.probes} token list and
     * never the direct property, so the standalone switch a low-memory run would reach for to
     * serialise compiles was silently ignored and the cap stayed 4. The probes token still works
     * as the fallback, and the result is clamped to at least 1: a cap of 0 or less would make every
     * compile wait out {@link #slotWaitMs()} and then refuse, failing the whole pack.
     */
    private static final int MAX_CONCURRENT_COMPILES = maxConcurrentCompiles(
            System.getProperty("facet.shaderc.maxConcurrent"),
            org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.shaderc.maxConcurrent"));

    /**
     * Resolves the compile cap: the direct property first, then the probes token, then 4, clamped
     * to at least 1. The direct value is ASCII-trimmed and decoded with the same grammar
     * {@code probeInt} applies to the token, so a padded value from a launcher or config still
     * takes; an unset or unrecognised direct value falls through to the token rather than pinning
     * the default over it. Pure and package-private so the contract test can drive it.
     */
    static int maxConcurrentCompiles(String directValue, Integer probeValue) {
        Integer parsed = null;
        if (directValue != null) {
            String trimmed = asciiTrim(directValue);
            if (!trimmed.isEmpty()) {
                try {
                    parsed = Integer.decode(trimmed);
                } catch (NumberFormatException ignored) {
                    // An unrecognised direct value is a typo, not a reason to fail class load over.
                }
            }
        }
        int value = parsed != null ? parsed.intValue()
                : probeValue != null ? probeValue.intValue() : 4;
        return Math.max(1, value);
    }

    /** Trims ASCII whitespace only; a control pad is not switch whitespace. */
    private static String asciiTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }

    /**
     * Single-flight registry for the graphics route, keyed by the disk-cache key: at most one native
     * compile of a given stage source is ever in flight. A second caller for the identical source joins
     * the registered flight instead of starting a duplicate glslang compile. The entry survives a
     * caller-side timeout - the abandoned worker completes it through its harvest when it finishes, and
     * removes it when it settles - because the pre-flight shape re-ran the identical compile on every
     * retry: leg492's cold run timed the same 103,839-char source (key {@code 6e274aa8d649}) out twice,
     * and every duplicate is another multi-GB native compile feeding the swap accumulation that
     * OOM-killed the process (LEG492B-COMP-COLD-2026-12-07). A worker that never finishes leaks its
     * entry, exactly like its in-flight slot; both are bounded by {@link #MAX_CONCURRENT_COMPILES}.
     */
    private static final java.util.concurrent.ConcurrentHashMap<String,
            java.util.concurrent.CompletableFuture<byte[]>> COMPILES_BY_KEY =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final java.util.concurrent.atomic.AtomicInteger COMPILES_IN_FLIGHT =
            new java.util.concurrent.atomic.AtomicInteger();
    /** Compiles abandoned at the deadline; the worker's fate is named in {@link #compile}'s timeout branch. */
    private static final java.util.concurrent.atomic.AtomicLong COMPILE_TIMEOUTS =
            new java.util.concurrent.atomic.AtomicLong();
    /** Abandoned compiles that eventually finished and had their result harvested into the disk cache. */
    private static final java.util.concurrent.atomic.AtomicLong COMPILE_LATE_HARVESTS =
            new java.util.concurrent.atomic.AtomicLong();
    /** Compiles refused because {@link #MAX_CONCURRENT_COMPILES} were already in flight. */
    private static final java.util.concurrent.atomic.AtomicLong COMPILE_CONCURRENCY_REFUSALS =
            new java.util.concurrent.atomic.AtomicLong();
    /** Compiles that had to wait for a free slot (and then got one, or were refused). */
    private static final java.util.concurrent.atomic.AtomicLong COMPILE_SLOT_WAITS =
            new java.util.concurrent.atomic.AtomicLong();

    private ModShaderCompiler() {
    }

    /** {@return whether the binding and its native load}; checked once, the failure kept for the log. */
    public static synchronized boolean available() {
        if (available == null) {
            try {
                // Initialising the binding class is where LWJGL loads the native, so its throwable is the diagnosis
                // (2026-10-19: the real failure was the core liblwjgl.so, not shaderc).
                Class.forName("org.lwjgl.util.shaderc.Shaderc");
                Holder.probe();
                available = Boolean.TRUE;
                unavailableReason = "none";
            } catch (Throwable missing) {
                available = Boolean.FALSE;
                StringBuilder chain = new StringBuilder();
                for (Throwable t = missing; t != null && chain.length() < 400; t = t.getCause()) {
                    chain.append(chain.length() == 0 ? "" : " <- ").append(t.getClass().getSimpleName()).append(": ")
                            .append(t.getMessage());
                }
                unavailableReason = chain.toString();
            }
        }
        return available.booleanValue();
    }

    public static synchronized String unavailableReason() {
        return unavailableReason;
    }

    /**
     * {@return the SPIR-V words of one stage}, served from the {@link SpirvDiskCache} when a
     * previous run already compiled this exact stage: a cache hit needs no shaderc at all, so it
     * also succeeds on a run where the binding is absent. On a miss this compiles with shaderc
     * (see {@link #compileWithShaderc}) and stores the result for the next run.
     */
    public static byte[] compile(String source, boolean vertex) {
        byte[] cached = SpirvDiskCache.load(source, vertex);
        if (cached != null) {
            return cached;
        }
        String key = SpirvDiskCache.keyFor(source, vertex);
        java.util.concurrent.CompletableFuture<byte[]> flight =
                new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<byte[]> existing = COMPILES_BY_KEY.putIfAbsent(key, flight);
        if (existing != null) {
            return joinFlight(existing);
        }
        try {
            byte[] compiled = compileWithShaderc(source, vertex,
                    lateResult -> {
                        SpirvDiskCache.store(source, vertex, lateResult);
                        flight.complete(lateResult);
                    },
                    () -> {
                        // The abandoned worker settled: on a late success the harvest above already
                        // completed the flight (this completion is then a no-op); on a late failure
                        // this is what wakes the joiners. Either way the key is free for a fresh
                        // attempt from here on.
                        flight.completeExceptionally(new ShadercTimeoutException(
                                "the abandoned compile of this stage settled without a result"));
                        COMPILES_BY_KEY.remove(key, flight);
                    });
            if (compiled != null) {
                SpirvDiskCache.store(source, vertex, compiled);
            }
            flight.complete(compiled);
            COMPILES_BY_KEY.remove(key, flight);
            return compiled;
        } catch (ShadercTimeoutException timeout) {
            // The worker is abandoned, not dead: the flight stays registered so a retry of the
            // identical stage joins this same native compile (whose harvest completes the flight)
            // instead of paying for - and holding native memory for - a second identical compile.
            throw timeout;
        } catch (RuntimeException | Error failure) {
            flight.completeExceptionally(failure);
            COMPILES_BY_KEY.remove(key, flight);
            throw failure;
        }
    }

    /**
     * Waits on another caller's in-flight compile of the identical stage, under the same deadline a
     * compile of one's own would get. A joiner whose deadline passes is refused with a
     * {@link ShadercTimeoutException}; the flight itself continues and its late result is cached.
     */
    private static byte[] joinFlight(java.util.concurrent.CompletableFuture<byte[]> existing) {
        long timeoutMs = compileTimeoutMs();
        try {
            if (timeoutMs > 0L) {
                return existing.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            return existing.get();
        } catch (java.util.concurrent.TimeoutException stillRunning) {
            throw new ShadercTimeoutException("an identical stage compile is still in flight past "
                    + timeoutMs + " ms; refusing this attempt (the in-flight compile continues"
                    + " and its result will be cached)");
        } catch (java.util.concurrent.ExecutionException failure) {
            Throwable cause = failure.getCause();
            throw cause instanceof RuntimeException runtime ? runtime
                    : new IllegalStateException("shaderc threw: " + cause, cause);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while joining an in-flight shader compile",
                    interrupted);
        }
    }

    /**
     * Compiles a compute stage. The disk cache's key space is the graphics pair (vertex /
     * fragment), so compute compiles always run shaderc; pack compute sources are few and
     * small, and the deadline/concurrency discipline of the graphics route applies unchanged.
     */
    public static byte[] compileCompute(String source) {
        return compileWithShaderc(source, org.lwjgl.util.shaderc.Shaderc.shaderc_compute_shader);
    }

    /**
     * Compiles a geometry stage. Like compute it stays out of the disk cache's
     * vertex/fragment key space and always runs shaderc, under the same
     * deadline/concurrency discipline.
     */
    public static byte[] compileGeometry(String source) {
        return compileWithShaderc(source, org.lwjgl.util.shaderc.Shaderc.shaderc_geometry_shader);
    }

    /**
     * {@return the SPIR-V words of one stage}; throws with shaderc's message when the stage does not compile, and
     * throws when the stage does not compile <em>in time</em> - the caller (the converter's program machine) already
     * turns any {@code RuntimeException} from here into a refused program, so a stuck compile now fails the one
     * program instead of the whole frame loop.
     */
    private static byte[] compileWithShaderc(String source, boolean vertex,
            java.util.function.Consumer<byte[]> lateResultHarvest, Runnable lateSettled) {
        return compileWithShaderc(source, vertex
                ? org.lwjgl.util.shaderc.Shaderc.shaderc_vertex_shader
                : org.lwjgl.util.shaderc.Shaderc.shaderc_fragment_shader,
                SpirvDiskCache.keyFor(source, vertex).substring(0, 12), lateResultHarvest, lateSettled);
    }

    private static byte[] compileWithShaderc(String source, int shaderKind) {
        return compileWithShaderc(source, shaderKind, null, null, null);
    }

    /**
     * Runs one shaderc compile on a worker under the deadline. When the deadline passes, the caller is
     * released with a {@link ShadercTimeoutException} but the worker is <em>not</em> discarded: if it
     * eventually produces a result and a {@code lateResultHarvest} was supplied (the graphics route
     * passes the disk-cache store), the result is harvested through it, so the compile's cost is paid
     * once per source instead of once per attempt. The worker also holds its in-flight slot until it
     * finishes, so abandoned compiles count against {@code MAX_CONCURRENT_COMPILES} exactly like live
     * ones. The compute/geometry routes pass no harvest: the
     * disk cache's key space is the graphics pair, so their late results are still dropped (counted
     * in the timeout line, named as a residual in COMP-SHADERC-SEAT-2026-12-07).
     */
    private static byte[] compileWithShaderc(String source, int shaderKind, String sourceKey,
            java.util.function.Consumer<byte[]> lateResultHarvest, Runnable lateSettled) {
        boolean vertex = shaderKind == org.lwjgl.util.shaderc.Shaderc.shaderc_vertex_shader;
        long timeoutMs = compileTimeoutMs();
        if (!available()) {
            throw new IllegalStateException("shaderc unavailable: " + unavailableReason());
        }
        acquireCompileSlot(sourceKey);
        // The in-flight slot is held until the worker actually finishes - NOT until the
        // caller stops waiting at the deadline. The previous shape released the slot in a
        // finally around the join, so every timed-out compile freed its slot while its
        // native compile kept running: the cap never bounded the compiles alive at once,
        // and a cold Complementary boot piled abandoned glslang workers up until the
        // process had touched ~21 GB of anonymous memory (nearly all of it swapped out)
        // and the kernel OOM-killed it (2026-12-07, COMP-OOM-DIAG-2026-12-07). With the
        // slot held, live plus abandoned compiles together never exceed
        // MAX_CONCURRENT_COMPILES; a caller that arrives while every slot is busy waits
        // for one to free (see acquireCompileSlot). The release is idempotent: the
        // worker releases when it finishes (after the harvest attempt), and the caller
        // releases only when the worker could not be started at all.
        java.util.concurrent.atomic.AtomicBoolean slotReleased =
                new java.util.concurrent.atomic.AtomicBoolean();
        Runnable releaseSlot = () -> {
            if (slotReleased.compareAndSet(false, true)) {
                COMPILES_IN_FLIGHT.decrementAndGet();
            }
        };
        byte[][] out = new byte[1][];
        Throwable[] thrown = new Throwable[1];
        java.util.concurrent.atomic.AtomicBoolean abandoned =
                new java.util.concurrent.atomic.AtomicBoolean();
        Thread worker = new Thread(null, () -> {
            try {
                try {
                    out[0] = Holder.compile(source, shaderKind);
                } catch (Throwable failure) {
                    thrown[0] = failure;
                }
                if (out[0] != null && lateResultHarvest != null && abandoned.get()) {
                    // The caller already gave up on this compile; the result is still worth keeping.
                    // Storing it here is what turns a >deadline stage from permanently uncompilable
                    // into merely slow once. The store swallows its own failures; the catch is a
                    // second belt so a harvest problem can never kill the worker noisily.
                    try {
                        lateResultHarvest.accept(out[0]);
                        long harvests = COMPILE_LATE_HARVESTS.incrementAndGet();
                        System.out.println("[Facet] FACET_MOD_SHADERC_LATE_STORE sourceKey=" + sourceKey
                                + " vertex=" + vertex + " sourceChars=" + source.length()
                                + " spirvBytes=" + out[0].length + " lateHarvests=" + harvests
                                + " (an abandoned compile finished; its result is in the disk cache)");
                    } catch (Throwable ignored) {
                        // The cache store counts its own failures; nothing else to do on a dead worker.
                    }
                }
            } finally {
                if (abandoned.get() && lateSettled != null) {
                    // The single-flight owner already timed out and left; settling here is what
                    // completes its flight (a late failure) or frees its key (a late success,
                    // whose harvest above already completed the flight). Swallowed like the
                    // harvest: nothing on a dead worker may throw.
                    try {
                        lateSettled.run();
                    } catch (Throwable ignored) {
                        // The flight's owner counts its own failures; nothing else to do here.
                    }
                }
                releaseSlot.run();
            }
        }, "facet-mod-shaderc", COMPILE_STACK_BYTES);
        worker.setDaemon(true);
        try {
            worker.start();
        } catch (RuntimeException | Error startFailure) {
            releaseSlot.run();
            throw startFailure;
        }
        try {
            if (timeoutMs > 0L) {
                worker.join(timeoutMs);
            } else {
                worker.join();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while compiling", interrupted);
        }
        if (worker.isAlive()) {
            // The deadline passed with the worker still inside shaderc. Releasing its compiler from here
            // would race the native compile it is running, so the worker is abandoned: it is a daemon (the
            // process can still exit), and if it ever returns, its own finally releases the handles - and,
            // on the graphics route, its result is harvested into the disk cache (above). The worker also
            // keeps its in-flight slot until it finishes, so the concurrency cap bounds abandoned compiles
            // too. What leaks for a truly stuck compile is one worker, one shaderc compiler and one slot
            // until process exit - named and counted here, against the previous shape where the render
            // thread itself never came back.
            abandoned.set(true);
            long timeouts = COMPILE_TIMEOUTS.incrementAndGet();
            System.out.println("[Facet] FACET_MOD_SHADERC_TIMEOUT timeoutMs=" + timeoutMs
                    + " vertex=" + vertex + " sourceChars=" + source.length()
                    + " sourceKey=" + (sourceKey == null ? "-" : sourceKey)
                    + " timeouts=" + timeouts
                    + " (the worker is abandoned; the program is refused for this attempt"
                    + (lateResultHarvest == null ? "" : "; a late finish will be cached") + ")");
            throw new ShadercTimeoutException("shaderc compile did not finish within " + timeoutMs
                    + " ms; refusing the program for this attempt (worker abandoned"
                    + (lateResultHarvest == null ? ")" : "; its late result will be cached)"));
        }
        if (thrown[0] != null) {
            throw thrown[0] instanceof RuntimeException runtime ? runtime
                    : new IllegalStateException("shaderc threw: " + thrown[0], thrown[0]);
        }
        return out[0];
    }

    /**
     * Takes one in-flight slot, waiting up to {@link #slotWaitMs()} for one to free
     * when all are busy. The slot is released by the worker that the caller is about
     * to start (see the release discipline in {@link #compileWithShaderc}); a caller
     * that throws here never took a slot and owes no release.
     */
    private static void acquireCompileSlot(String sourceKey) {
        if (COMPILES_IN_FLIGHT.incrementAndGet() <= MAX_CONCURRENT_COMPILES) {
            return;
        }
        COMPILES_IN_FLIGHT.decrementAndGet();
        long waitMs = slotWaitMs();
        COMPILE_SLOT_WAITS.incrementAndGet();
        long deadlineNanos = System.nanoTime() + Math.max(0L, waitMs) * 1_000_000L;
        while (true) {
            if (COMPILES_IN_FLIGHT.incrementAndGet() <= MAX_CONCURRENT_COMPILES) {
                return;
            }
            COMPILES_IN_FLIGHT.decrementAndGet();
            if (System.nanoTime() >= deadlineNanos) {
                COMPILE_CONCURRENCY_REFUSALS.incrementAndGet();
                throw new ShadercConcurrencyRefusalException("too many concurrent shader compiles (limit "
                        + MAX_CONCURRENT_COMPILES + "); no slot freed within " + waitMs
                        + " ms, refusing this program (sourceKey="
                        + (sourceKey == null ? "-" : sourceKey) + ")");
            }
            try {
                Thread.sleep(25L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                COMPILE_CONCURRENCY_REFUSALS.incrementAndGet();
                throw new IllegalStateException("interrupted while waiting for a shader compile slot",
                        interrupted);
            }
        }
    }

    /** {@return the timeout and concurrency refusals so far}, in the census style of the stub's summaries. */
    public static String compileRefusalSummary() {
        return "shadercTimeouts=" + COMPILE_TIMEOUTS.get()
                + " shadercLateHarvests=" + COMPILE_LATE_HARVESTS.get()
                + " shadercConcurrencyRefusals=" + COMPILE_CONCURRENCY_REFUSALS.get()
                + " shadercSlotWaits=" + COMPILE_SLOT_WAITS.get()
                + " " + SpirvDiskCache.summary();
    }

    /** The only class that names the binding; loaded after {@link #available()} succeeded. */
    private static final class Holder {
        static void probe() {
            long compiler = org.lwjgl.util.shaderc.Shaderc.shaderc_compiler_initialize();
            if (compiler == 0L) {
                throw new IllegalStateException("shaderc_compiler_initialize returned null");
            }
            org.lwjgl.util.shaderc.Shaderc.shaderc_compiler_release(compiler);
        }

        static byte[] compile(String source, int shaderKind) {
            long compiler = org.lwjgl.util.shaderc.Shaderc.shaderc_compiler_initialize();
            if (compiler == 0L) {
                throw new IllegalStateException("shaderc_compiler_initialize returned null");
            }
            long options = 0L;
            long result = 0L;
            ByteBuffer sourceBytes = null;
            ByteBuffer fileNameBytes = null;
            ByteBuffer entryPointBytes = null;
            try {
                options = org.lwjgl.util.shaderc.Shaderc.shaderc_compile_options_initialize();
                if (options == 0L) {
                    // probe() has always checked its compiler handle; compile() did not check either of its own,
                    // so a native-side allocation failure would have been called through a null handle
                    // (audit-gl-deep G5).
                    throw new IllegalStateException("shaderc_compile_options_initialize returned null");
                }
                org.lwjgl.util.shaderc.Shaderc.shaderc_compile_options_set_target_env(options,
                        org.lwjgl.util.shaderc.Shaderc.shaderc_target_env_vulkan,
                        org.lwjgl.util.shaderc.Shaderc.shaderc_env_version_vulkan_1_2);
                org.lwjgl.util.shaderc.Shaderc.shaderc_compile_options_set_optimization_level(options,
                        org.lwjgl.util.shaderc.Shaderc.shaderc_optimization_level_performance);
                // Use native heap allocation instead of LWJGL's CharSequence overload, which encodes onto the
                // 64 KiB thread-local MemoryStack and throws OutOfMemoryError ("Out of stack space.") on large
                // shader-pack stages such as ComplementaryReimagined's gbuffers_terrain.fsh.
                sourceBytes = org.lwjgl.system.MemoryUtil.memUTF8(source, false);
                fileNameBytes = org.lwjgl.system.MemoryUtil.memUTF8("facet-mod-program", true);
                entryPointBytes = org.lwjgl.system.MemoryUtil.memUTF8("main", true);
                result = org.lwjgl.util.shaderc.Shaderc.shaderc_compile_into_spv(compiler, sourceBytes,
                        shaderKind,
                        fileNameBytes, entryPointBytes, options);
                if (result == 0L) {
                    throw new IllegalStateException("shaderc_compile_into_spv returned null");
                }
                if (org.lwjgl.util.shaderc.Shaderc.shaderc_result_get_compilation_status(result)
                        != org.lwjgl.util.shaderc.Shaderc.shaderc_compilation_status_success) {
                    String log = org.lwjgl.util.shaderc.Shaderc.shaderc_result_get_error_message(result);
                    throw new IllegalStateException("shaderc: " + (log == null ? "no message" : log.strip()));
                }
                ByteBuffer bytes = org.lwjgl.util.shaderc.Shaderc.shaderc_result_get_bytes(result);
                if (bytes == null) {
                    throw new IllegalStateException("shaderc produced no bytes");
                }
                byte[] spirv = new byte[bytes.remaining()];
                bytes.get(spirv);
                return spirv;
            } finally {
                if (entryPointBytes != null) {
                    org.lwjgl.system.MemoryUtil.memFree(entryPointBytes);
                }
                if (fileNameBytes != null) {
                    org.lwjgl.system.MemoryUtil.memFree(fileNameBytes);
                }
                if (sourceBytes != null) {
                    org.lwjgl.system.MemoryUtil.memFree(sourceBytes);
                }
                if (result != 0L) {
                    org.lwjgl.util.shaderc.Shaderc.shaderc_result_release(result);
                }
                if (options != 0L) {
                    org.lwjgl.util.shaderc.Shaderc.shaderc_compile_options_release(options);
                }
                org.lwjgl.util.shaderc.Shaderc.shaderc_compiler_release(compiler);
            }
        }
    }
}
