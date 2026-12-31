package org.soutalab.facet.impl.profile;

import org.soutalab.facet.core.DebugProps;

/**
 * The client loop's own tick timing, which no other instrument in this project covers.
 * <p>
 * The (g) comparison left ~17.4 ms per frame unattributed: the renderer bracket, the present path, the deferred and
 * bootstrap submission waits, the frame-fence and slot waits and the swapchain all account for about 21 ms of a
 * 38.7 ms interval, and the rest is the client loop itself - this scene runs 1.11 world ticks per frame (241 ticks
 * over 217 frames), and the tick happens inside the interval and outside every renderer bracket. That gap was named
 * but not measured, which is what this class exists to fix: {@code Minecraft.runTick} is timed head to return, and
 * the fixture reports the total, the count and the worst beside its own frame count, so "renderer vs tick" can be
 * split in one leg.
 * <p>
 * The loop brackets extend the same idea one level up. {@code runTick} does not render:
 * {@code Minecraft.runGameLoop} runs the tick batch, then the render section (which the frame brackets cover) and
 * {@code updateDisplay} (the present path, where the swapchain's acquire/vsync wait lives), then the fps-limit sync -
 * and none of that loop span was measured. Measured 2026-10-17 (legs {@code loading-resize-state2-*}): the
 * warm-window interval ran about 3x the frame bracket (AMD 54.5 ms interval vs 18.0 ms frame) and the difference was
 * unmeasured. {@code updateDisplay} is counted only while a loop is open, so the loading phase's own
 * {@code updateDisplay} calls ({@code drawSplashScreen}, {@code Minecraft.resize}) cannot join the per-frame mean.
 * <p>
 * Units are milliseconds in the summary and nanoseconds in the accumulators. The limitation to state when quoting it:
 * this is the <em>client</em> side as {@code runTick}/{@code runGameLoop} execute it, so the integrated server's own
 * thread is not included; a tick that spends its time waiting for the server shows up here as tick time, not as
 * renderer time.
 */
public final class GameLoopTiming {
    private static final java.util.concurrent.atomic.AtomicLong tickNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong tickCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong worstTickNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong loopNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong loopCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong worstLoopNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong displayUpdateNanos =
            new java.util.concurrent.atomic.AtomicLong();
    /** The framebuffer blit ({@code framebufferRender}) and the fps-limit sync, both inside the loop. */
    private static final java.util.concurrent.atomic.AtomicLong blitNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong syncNanos =
            new java.util.concurrent.atomic.AtomicLong();
    /** The render section ({@code updateCameraAndRender}) inside the loop - the frame brackets live inside it. */
    private static final java.util.concurrent.atomic.AtomicLong renderNanos =
            new java.util.concurrent.atomic.AtomicLong();
    /** The scheduled-task drain inside the loop - the queue the game's own work joins, chunk uploads included. */
    private static final java.util.concurrent.atomic.AtomicLong scheduledNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong scheduledCount =
            new java.util.concurrent.atomic.AtomicLong();
    /**
     * The render section's non-frame pieces: the framebuffer bind + clear wrapper around
     * {@code updateCameraAndRender} ("renderWrapper"), the toast draw ("toasts") and Forge's render-tick hooks
     * ("fmlRenderTicks") - together they name the share the frame bracket cannot see.
     */
    private static final java.util.concurrent.atomic.AtomicLong renderWrapperNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong toastNanos =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong fmlTickNanos =
            new java.util.concurrent.atomic.AtomicLong();
    /** The start of the tick currently executing, or 0 when none is. */
    private static volatile long openNanos;
    /** The start of the loop currently executing, or 0 when none is. */
    private static volatile long openLoopNanos;
    /** The start of the updateDisplay currently executing inside a loop, or 0 when none is. */
    private static volatile long openDisplayNanos;
    /** The start of the blit / fps-sync / render section currently executing inside a loop, or 0 when none is. */
    private static volatile long openBlitNanos, openSyncNanos, openRenderNanos;
    /** updateDisplay re-entry depth: resize() calls it again from checkWindowResize inside the outer call. */
    private static int displayDepth;
    /** updateDisplay time accumulated inside the open loop, in nanoseconds. */
    private static long displayInsideLoop;
    /** framebufferRender time accumulated inside the open loop, in nanoseconds. */
    private static long blitInsideLoop;
    /** Display.sync time accumulated inside the open loop, in nanoseconds. */
    private static long syncInsideLoop;
    /** Tick time accumulated inside the open loop, in nanoseconds. */
    private static long tickInsideLoop;
    /** Render section (updateCameraAndRender) time accumulated inside the open loop, in nanoseconds. */
    private static long renderInsideLoop;
    /** Scheduled-task time accumulated inside the open loop, in nanoseconds. */
    private static long scheduledInsideLoop;
    /** Scheduled-task count inside the open loop. */
    private static int scheduledTasksInsideLoop;
    /** The render-section's wrapper/toast/FML pieces inside the open loop, in nanoseconds. */
    private static long renderWrapperInsideLoop, toastInsideLoop, fmlTickInsideLoop;
    /** Snapshots of the most recently closed loop, for the fixture's per-slow-frame entry. */
    private static volatile long lastLoopNanos, lastLoopTickNanos, lastLoopDisplayNanos;
    private static volatile long lastLoopBlitNanos, lastLoopSyncNanos;

    private GameLoopTiming() {
    }

    /**
     * {@code -Dfacet.debug.frameTail=true}: which part of the loop the slowest tenth of loops spend their extra time
     * in. The fixture's p95 is a loop-interval percentile, and the tick share alone did not separate it (JFR: the tick
     * is 3.6% of the client thread on both renderers), so each batch of loops is split at its own p90 and the mean of
     * every loop component is printed for both halves.
     */
    private static final boolean TAIL = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.debug.frameTail");
    private static final int TAIL_BATCH = 2000;
    // Frozen: each index is the tailRows column noteTail fills (loop, tick, render,
    // display, blit, sync, scheduled, wrapper, toast, fmlTick) and the frame-tail
    // summaries print by, so a writable array would let a held reference rename a
    // column and mislabel which loop part the split measured.
    private static final java.util.List<String> TAIL_PARTS = java.util.List.of("loop", "tick", "render", "display",
            "blit", "sync", "scheduled", "wrapper", "toast", "fmlTick");
    private static final long[][] tailRows = new long[TAIL_BATCH][TAIL_PARTS.size()];
    private static int tailCount;

    private static void noteTail(long loop) {
        long[] row = tailRows[tailCount++];
        row[0] = loop;
        row[1] = tickInsideLoop;
        row[2] = renderInsideLoop;
        row[3] = displayInsideLoop;
        row[4] = blitInsideLoop;
        row[5] = syncInsideLoop;
        row[6] = scheduledInsideLoop;
        row[7] = renderWrapperInsideLoop;
        row[8] = toastInsideLoop;
        row[9] = fmlTickInsideLoop;
        if (tailCount < TAIL_BATCH) {
            return;
        }
        tailCount = 0;
        long[] loops = new long[TAIL_BATCH];
        for (int i = 0; i < TAIL_BATCH; i++) {
            loops[i] = tailRows[i][0];
        }
        java.util.Arrays.sort(loops);
        long p90 = loops[TAIL_BATCH * 9 / 10];
        double[] slow = new double[TAIL_PARTS.size()];
        double[] rest = new double[TAIL_PARTS.size()];
        int slowCount = 0;
        int ticksSlow = 0;
        int ticksRest = 0;
        for (long[] r : tailRows) {
            boolean isSlow = r[0] >= p90;
            double[] into = isSlow ? slow : rest;
            for (int k = 0; k < TAIL_PARTS.size(); k++) {
                into[k] += r[k];
            }
            if (isSlow) {
                slowCount++;
                ticksSlow += r[1] > 0 ? 1 : 0;
            } else {
                ticksRest += r[1] > 0 ? 1 : 0;
            }
        }
        StringBuilder line = new StringBuilder("[Facet] FACET_FRAME_TAIL p90us=").append(p90 / 1000L)
                .append(" slow=").append(slowCount).append(" tickLoopsSlow=").append(ticksSlow)
                .append(" tickLoopsRest=").append(ticksRest);
        for (int k = 0; k < TAIL_PARTS.size(); k++) {
            line.append(' ').append(TAIL_PARTS.get(k)).append("us=")
                    .append(Math.round(slow[k] / Math.max(1, slowCount) / 1000.0)).append('/')
                    .append(Math.round(rest[k] / Math.max(1, TAIL_BATCH - slowCount) / 1000.0));
        }
        System.out.println(line);
        // The same batch split by whether a tick ran inside the loop, and the tick loops' own slowest tenth: at several
        // hundred loops per second only a few percent carry a tick and those are the p99 band, so this says whether a
        // tick loop's tail is the tick, the frame drawn after it, or the present.
        long[] tickLoops = new long[TAIL_BATCH];
        int tickCountInBatch = 0;
        for (long[] r : tailRows) {
            if (r[1] > 0) tickLoops[tickCountInBatch++] = r[0];
        }
        if (tickCountInBatch > 0) {
            java.util.Arrays.sort(tickLoops, 0, tickCountInBatch);
            long tickP90 = tickLoops[tickCountInBatch * 9 / 10];
            double[] withTick = new double[TAIL_PARTS.size()];
            double[] tickSlow = new double[TAIL_PARTS.size()];
            double[] noTick = new double[TAIL_PARTS.size()];
            int tickSlowCount = 0;
            for (long[] r : tailRows) {
                double[] into = r[1] > 0 ? withTick : noTick;
                for (int k = 0; k < TAIL_PARTS.size(); k++) {
                    into[k] += r[k];
                }
                if (r[1] > 0 && r[0] >= tickP90) {
                    tickSlowCount++;
                    for (int k = 0; k < TAIL_PARTS.size(); k++) {
                        tickSlow[k] += r[k];
                    }
                }
            }
            StringBuilder split = new StringBuilder("[Facet] FACET_FRAME_TICK_SPLIT tickLoops=").append(tickCountInBatch)
                    .append(" tickP90us=").append(tickP90 / 1000L).append(" tickSlow=").append(tickSlowCount);
            for (int k = 0; k < TAIL_PARTS.size(); k++) {
                split.append(' ').append(TAIL_PARTS.get(k)).append("us=")
                        .append(Math.round(tickSlow[k] / Math.max(1, tickSlowCount) / 1000.0)).append('/')
                        .append(Math.round(withTick[k] / tickCountInBatch / 1000.0)).append('/')
                        .append(Math.round(noTick[k] / Math.max(1, TAIL_BATCH - tickCountInBatch) / 1000.0));
            }
            System.out.println(split.append(" (slowest tenth of tick loops / all tick loops / loops without a tick)"));
        }
    }

    /** Called at the head of the client tick. */
    public static void tickStarted() {
        openNanos = System.nanoTime();
    }

    /**
     * Called at the return of the client tick. A tick that never reaches its return (an exception on the way out)
     * leaves the accumulator untouched rather than recording a span that never ended.
     */
    public static void tickEnded() {
        long started = openNanos;
        if (started == 0L) {
            return;
        }
        openNanos = 0L;
        long elapsed = System.nanoTime() - started;
        tickNanos.addAndGet(elapsed);
        tickCount.incrementAndGet();
        worstTickNanos.accumulateAndGet(elapsed, Math::max);
        org.soutalab.facet.vulkan.FramePassTimings.noteTick();
        // The inter-frame breakdown (q-facet-v040-2802): this tick ran between the
        // previous frame's end and the next frame's begin, so its execution time is
        // the tick part of that frame's interFrameWall.
        org.soutalab.facet.vulkan.FramePassTimings.noteInterFrameTick(elapsed);
        if (openLoopNanos != 0L) {
            tickInsideLoop += elapsed;
        }
    }

    /**
     * Called at the head of the game loop. Resets the loop-local accumulators, so an updateDisplay or tick inside this
     * loop is attributed to this loop's span.
     */
    public static void loopStarted() {
        openLoopNanos = System.nanoTime();
        displayInsideLoop = 0L;
        blitInsideLoop = 0L;
        syncInsideLoop = 0L;
        tickInsideLoop = 0L;
        renderInsideLoop = 0L;
        scheduledInsideLoop = 0L;
        scheduledTasksInsideLoop = 0;
        renderWrapperInsideLoop = 0L;
        toastInsideLoop = 0L;
        fmlTickInsideLoop = 0L;
    }

    /**
     * Called at the return of the game loop. The same unpaired-start rule as {@link #tickEnded()} applies: a loop that
     * never returns records nothing.
     */
    public static void loopEnded() {
        long started = openLoopNanos;
        if (started == 0L) {
            return;
        }
        openLoopNanos = 0L;
        long elapsed = System.nanoTime() - started;
        loopNanos.addAndGet(elapsed);
        loopCount.incrementAndGet();
        worstLoopNanos.accumulateAndGet(elapsed, Math::max);
        lastLoopNanos = elapsed;
        lastLoopTickNanos = tickInsideLoop;
        lastLoopDisplayNanos = displayInsideLoop;
        lastLoopBlitNanos = blitInsideLoop;
        lastLoopSyncNanos = syncInsideLoop;
        if (TAIL) {
            noteTail(elapsed);
        }
        displayUpdateNanos.addAndGet(displayInsideLoop);
        blitNanos.addAndGet(blitInsideLoop);
        syncNanos.addAndGet(syncInsideLoop);
        renderNanos.addAndGet(renderInsideLoop);
        scheduledNanos.addAndGet(scheduledInsideLoop);
        scheduledCount.addAndGet(scheduledTasksInsideLoop);
        renderWrapperNanos.addAndGet(renderWrapperInsideLoop);
        toastNanos.addAndGet(toastInsideLoop);
        fmlTickNanos.addAndGet(fmlTickInsideLoop);
        displayInsideLoop = 0L;
        blitInsideLoop = 0L;
        syncInsideLoop = 0L;
        tickInsideLoop = 0L;
        renderInsideLoop = 0L;
        scheduledInsideLoop = 0L;
        scheduledTasksInsideLoop = 0;
        renderWrapperInsideLoop = 0L;
        toastInsideLoop = 0L;
        fmlTickInsideLoop = 0L;
    }

    /**
     * Called around {@code entityRenderer.updateCameraAndRender} inside {@code runGameLoop}; the call site is a
     * redirect wrapper in {@code MinecraftMixin}, so the span is inside a loop by construction. The frame brackets
     * are nested inside this call, so "loop minus render" separates render-side work from the tick/display/other-loop
     * share the frame bracket cannot name.
     */
    public static void renderStarted() {
        openRenderNanos = openLoopNanos != 0L ? System.nanoTime() : 0L;
    }

    /** Called at the return of {@code entityRenderer.updateCameraAndRender}. */
    public static void renderEnded() {
        long started = openRenderNanos;
        if (started == 0L) {
            return;
        }
        openRenderNanos = 0L;
        renderInsideLoop += System.nanoTime() - started;
    }

    /**
     * Called around one {@code Util.runTask} in the {@code scheduledExecutables} drain: chunk-mesh uploads, world
     * updates and mod tasks all queue there, so their share of the loop is named rather than folded into
     * {@code loopOther}. The redirect wrapper runs one task; the elapsed time is that task's whole cost.
     */
    public static long scheduledTaskStarted() {
        return openLoopNanos != 0L ? System.nanoTime() : 0L;
    }

    /** Called after a {@code Util.runTask} returns inside the drain. */
    public static void scheduledTaskEnded(long started) {
        scheduledTaskEnded(started, null);
    }

    /** Slow-task threshold for the drain instrument: one task at or above this is named in the log. */
    static final long SLOW_SCHEDULED_TASK_NANOS = 4_000_000L;

    /** Cap on slow-task log lines per run, so a pathological drain cannot flood the log it is measuring. */
    static final int SLOW_SCHEDULED_TASK_LOG_CAP = 200;

    private static final java.util.concurrent.atomic.AtomicInteger slowScheduledTaskLines =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Called after a {@code Util.runTask} returns inside the drain, with the task itself so a slow task can be
     * named. gateleg16 (2026-12-31) showed a 146.2ms scheduledTasks burst over tick 570..574 that the aggregate
     * schedMean could not attribute: vanilla/mod packet work and Facet-side hooks both drain through here. A task
     * at or above {@link #SLOW_SCHEDULED_TASK_NANOS} is logged once with its unwrapped class name and elapsed
     * milliseconds, which is the evidence that separates the two.
     */
    public static void scheduledTaskEnded(long started, Object task) {
        if (started == 0L) {
            return;
        }
        long elapsed = System.nanoTime() - started;
        scheduledInsideLoop += elapsed;
        scheduledTasksInsideLoop++;
        if (task != null && elapsed >= SLOW_SCHEDULED_TASK_NANOS
                && slowScheduledTaskLines.incrementAndGet() <= SLOW_SCHEDULED_TASK_LOG_CAP) {
            System.out.println("[Facet] FACET_SCHED_TASK_SLOW task=" + describeScheduledTask(task)
                    + " elapsedMs=" + String.format(java.util.Locale.ROOT, "%.2f", elapsed / 1_000_000.0)
                    + " drainIndex=" + scheduledTasksInsideLoop);
        }
    }

    // ---- scheduledTasks frame budget (q-facet-v040-2805) ----

    /**
     * Per-frame budget for the {@code scheduledTasks} drain, in nanoseconds: {@code -Dfacet.scheduledTaskBudgetMs}
     * (default 3, the middle of the 2-4ms band the gateleg16 seat analysis prescribed; 0 or negative disables the
     * budget and restores the vanilla unlimited drain). gateleg16's seat was vanilla's unbounded drain executing
     * 26-141 SPacketChunkData tasks in one frame (71-155ms spikes, 80.3% of samples inside vanilla Chunk.read,
     * 0% in Facet code): capping the drain per frame removes the spike structurally instead of making any single
     * task cheaper.
     */
    static final long SCHEDULED_TASK_BUDGET_NANOS =
            org.soutalab.facet.core.DebugProps.integer("facet.scheduledTaskBudgetMs", 3) * 1_000_000L;

    /** Cap on budget-deferral log lines per run, same anti-flood rule as the slow-task instrument. */
    static final int SCHEDULED_BUDGET_LOG_CAP = 200;

    private static final java.util.concurrent.atomic.AtomicInteger budgetDeferLogLines =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * The budget deferral totals over the run, promoted to permanent summary instruments
     * (q-facet-v040-2809): the gate2803 leg found {@code FACET_SCHED_BUDGET_DEFER} lines 0 times in its log,
     * so the deferred amount could not be read back at all - the bounded log line (cap
     * {@link #SCHEDULED_BUDGET_LOG_CAP}) is not a readout. These atomics are the readout: {@link #summary()}
     * (which the validation fixture files into {@code facet-validation.json} as {@code gameTickSummary}) and
     * {@link #summaryDelta()} both carry them, so a leg reads the deferral count and the drain time spent at
     * deferral points whether or not any log line survived. Atomic, unlike the loop-local accumulators,
     * because the fixture reads them from its own thread at report time.
     */
    private static final java.util.concurrent.atomic.AtomicLong scheduledTasksDeferredTotal =
            new java.util.concurrent.atomic.AtomicLong();
    /** How many loops deferred at least one task over the run. */
    private static final java.util.concurrent.atomic.AtomicLong scheduledBudgetDeferEvents =
            new java.util.concurrent.atomic.AtomicLong();
    /** Drain time accumulated inside the loops that deferred, in nanoseconds, sampled at each deferral. */
    private static final java.util.concurrent.atomic.AtomicLong scheduledBudgetDeferredDrainNanos =
            new java.util.concurrent.atomic.AtomicLong();

    /** {@return how many scheduled tasks the frame budget has deferred over the run}. */
    public static long scheduledTasksDeferred() {
        return scheduledTasksDeferredTotal.get();
    }

    /** {@return how many loops have deferred at least one scheduled task over the run}. */
    public static long scheduledBudgetDeferEvents() {
        return scheduledBudgetDeferEvents.get();
    }

    /** {@return the drain time of the deferring loops, in milliseconds, sampled at each deferral}. */
    public static long scheduledBudgetDeferredDrainMillis() {
        return scheduledBudgetDeferredDrainNanos.get() / 1_000_000L;
    }

    /**
     * The budget decision, pure so a contract test can pin it: defer only once at least one task has run in this
     * loop (a single task always runs, however long it takes - the budget never starves the queue head) and the
     * drain's accumulated time has reached the budget. A disabled budget (0) never defers.
     */
    static boolean budgetExceeded(long drainNanos, int tasksRun, long budgetNanos) {
        return budgetNanos > 0L && tasksRun >= 1 && drainNanos >= budgetNanos;
    }

    /** Whether the drain for the loop currently open has spent its frame budget. */
    public static boolean scheduledTaskBudgetExceeded() {
        return budgetExceeded(scheduledInsideLoop, scheduledTasksInsideLoop, SCHEDULED_TASK_BUDGET_NANOS);
    }

    /**
     * Moves {@code current} (already polled by the vanilla drain loop) and every task still queued into
     * {@code hold}, preserving FIFO order, and returns how many were held. The vanilla loop then sees an empty
     * queue and exits; the held tasks run next frame instead of bursting this one. Pure queue surgery so a
     * contract test can pin the ordering without a running game.
     */
    public static int holdRemainingScheduledTasks(java.util.Queue<java.util.concurrent.FutureTask<?>> queue,
            java.util.Deque<java.util.concurrent.FutureTask<?>> hold,
            java.util.concurrent.FutureTask<?> current) {
        int held = 0;
        if (current != null) {
            hold.addLast(current);
            held++;
        }
        java.util.concurrent.FutureTask<?> queued;
        while ((queued = queue.poll()) != null) {
            hold.addLast(queued);
            held++;
        }
        return held;
    }

    /**
     * Puts held tasks back at the head of {@code queue}, ahead of anything enqueued while they were held (they
     * arrived earlier, so FIFO demands they run first), and clears {@code hold}. No-op when nothing is held.
     */
    public static void restoreHeldScheduledTasks(java.util.Deque<java.util.concurrent.FutureTask<?>> hold,
            java.util.Queue<java.util.concurrent.FutureTask<?>> queue) {
        if (hold.isEmpty()) {
            return;
        }
        if (queue instanceof java.util.Deque) {
            java.util.Deque<java.util.concurrent.FutureTask<?>> deque =
                    (java.util.Deque<java.util.concurrent.FutureTask<?>>) queue;
            java.util.Iterator<java.util.concurrent.FutureTask<?>> reverse = hold.descendingIterator();
            while (reverse.hasNext()) {
                deque.addFirst(reverse.next());
            }
        } else {
            java.util.List<java.util.concurrent.FutureTask<?>> later =
                    new java.util.ArrayList<>(queue);
            queue.clear();
            for (java.util.concurrent.FutureTask<?> task : hold) {
                queue.add(task);
            }
            queue.addAll(later);
        }
        hold.clear();
    }

    private static java.lang.reflect.Field scheduledTasksField;
    private static boolean scheduledTasksFieldUnavailable;

    /**
     * Resolves {@code Minecraft.scheduledTasks} (MCP name, or {@code field_71432_I} in SRG form) on the given
     * Minecraft instance, best effort: returns null when the field cannot be found or read, in which case the
     * caller must run the task rather than defer it - a lost task is worse than an over-budget frame.
     */
    @SuppressWarnings("unchecked")
    public static java.util.Queue<java.util.concurrent.FutureTask<?>> scheduledTasksQueue(Object minecraft) {
        if (minecraft == null || scheduledTasksFieldUnavailable) {
            return null;
        }
        try {
            if (scheduledTasksField == null) {
                scheduledTasksField = findField(minecraft.getClass(), "scheduledTasks", "field_71432_I");
                if (scheduledTasksField == null) {
                    scheduledTasksFieldUnavailable = true;
                    return null;
                }
                scheduledTasksField.setAccessible(true);
            }
            return (java.util.Queue<java.util.concurrent.FutureTask<?>>) scheduledTasksField.get(minecraft);
        } catch (Throwable ignored) {
            scheduledTasksFieldUnavailable = true;
            return null;
        }
    }

    private static java.lang.reflect.Field findField(Class<?> type, String... names) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (String name : names) {
                try {
                    return current.getDeclaredField(name);
                } catch (NoSuchFieldException ignored) {
                    // try the next name / superclass
                }
            }
        }
        return null;
    }

    /**
     * Records one budget deferral: the permanent totals above plus a bounded log line naming the spent
     * drain time. A non-positive count records nothing - a caller that held no task did not defer.
     */
    public static void noteScheduledTasksDeferred(int deferred) {
        if (deferred <= 0) {
            return;
        }
        long total = scheduledTasksDeferredTotal.addAndGet(deferred);
        scheduledBudgetDeferEvents.incrementAndGet();
        scheduledBudgetDeferredDrainNanos.addAndGet(scheduledInsideLoop);
        if (budgetDeferLogLines.incrementAndGet() <= SCHEDULED_BUDGET_LOG_CAP) {
            System.out.println("[Facet] FACET_SCHED_BUDGET_DEFER deferred=" + deferred
                    + " drainMs=" + String.format(java.util.Locale.ROOT, "%.2f", scheduledInsideLoop / 1_000_000.0)
                    + " budgetMs=" + String.format(java.util.Locale.ROOT, "%.2f",
                            SCHEDULED_TASK_BUDGET_NANOS / 1_000_000.0)
                    + " totalDeferred=" + total);
        }
    }

    /**
     * Names the work inside a scheduled task: {@code FutureTask} and the executors' runnable adapter hide the
     * real class, so unwrap {@code callable} / {@code task} reflectively (best effort, never throws). Pure and
     * static so a contract test can pin the unwrapping without a running game.
     */
    static String describeScheduledTask(Object task) {
        Object current = task;
        for (int depth = 0; depth < 4 && current != null; depth++) {
            Object inner = readField(current, "callable");
            if (inner == null) {
                inner = readField(current, "task");
            }
            if (inner == null || inner == current) {
                break;
            }
            current = inner;
        }
        return current == null ? "null" : current.getClass().getName();
    }

    private static Object readField(Object target, String name) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * The render-section pieces that sit outside the frame bracket: the framebuffer bind+clear wrapper, the toast
     * draw and Forge's render-tick hooks. Each named piece accumulates its own span, so "render minus frame" stops
     * being one unmeasured residue.
     */
    public static long renderPieceStarted() {
        return openLoopNanos != 0L ? System.nanoTime() : 0L;
    }

    /** @param which 0 = framebuffer bind/clear wrapper, 1 = toast draw, 2 = FML render-tick hook */
    public static void renderPieceEnded(int which, long started) {
        if (started == 0L) {
            return;
        }
        long elapsed = System.nanoTime() - started;
        if (which == 0) renderWrapperInsideLoop += elapsed;
        else if (which == 1) toastInsideLoop += elapsed;
        else fmlTickInsideLoop += elapsed;
    }

    /**
     * Called at the head of {@code Minecraft.updateDisplay}; only counted while a loop is open, and only the outermost
     * call is timed - {@code checkWindowResize} inside it can re-enter through {@code Minecraft.resize}, so a re-entry
     * is depth-counted rather than allowed to cut the outer span short.
     */
    public static void displayUpdateStarted() {
        if (openLoopNanos != 0L && displayDepth++ == 0) {
            openDisplayNanos = System.nanoTime();
        }
    }

    /** Called at the return of {@code Minecraft.updateDisplay}. */
    public static void displayUpdateEnded() {
        if (displayDepth > 0) {
            displayDepth--;
        }
        long started = openDisplayNanos;
        if (started == 0L || displayDepth != 0) {
            return;
        }
        openDisplayNanos = 0L;
        long displayElapsed = System.nanoTime() - started;
        displayInsideLoop += displayElapsed;
        // The inter-frame breakdown (q-facet-v040-2802): the display update presents
        // the previous frame after its frame bracket has closed, so its time is the
        // present part of the next frame's interFrameWall.
        org.soutalab.facet.vulkan.FramePassTimings.noteInterFramePresent(displayElapsed);
        // The loop span's display part (q-facet-v040-0713): the span from this display update's present
        // mark to here is the update's share of the outside interval. Filed here because this hook owns
        // the re-entry depth and loop-open guards the measurement needs.
        org.soutalab.facet.vulkan.FrameBudgetTimings.noteOutsideDisplayTail();
    }

    /**
     * Called around the framebuffer blit. The call sites are {@code @Redirect} wrappers inside {@code runGameLoop},
     * so the span is inside a loop by construction; the loop-open check keeps a hand-placed call from being counted.
     */
    public static void blitStarted() {
        openBlitNanos = openLoopNanos != 0L ? System.nanoTime() : 0L;
    }

    /** Called at the return of the framebuffer blit. */
    public static void blitEnded() {
        long started = openBlitNanos;
        if (started == 0L) {
            return;
        }
        openBlitNanos = 0L;
        blitInsideLoop += System.nanoTime() - started;
    }

    /** Called at the head of the loop's fps-limit sleep: the game's {@code Display.sync}, or facet's stand-in pace after {@code updateDisplay} on frames the sync call is not reached. */
    public static void syncStarted() {
        openSyncNanos = openLoopNanos != 0L ? System.nanoTime() : 0L;
    }

    /** Called at the return of the fps-limit {@code Display.sync}. */
    public static void syncEnded() {
        long started = openSyncNanos;
        if (started == 0L) {
            return;
        }
        openSyncNanos = 0L;
        syncInsideLoop += System.nanoTime() - started;
    }

    /** {@return how many client ticks were timed}. */
    public static long ticks() {
        return tickCount.get();
    }

    /** {@return the total time spent inside the client tick, in milliseconds}. */
    public static long totalMillis() {
        return tickNanos.get() / 1_000_000L;
    }

    /** {@return the worst single client tick, in milliseconds}. */
    public static long worstMillis() {
        return worstTickNanos.get() / 1_000_000L;
    }

    /** {@return how many game loops were timed}. */
    public static long loops() {
        return loopCount.get();
    }

    /** {@return the total time spent inside the game loop, in milliseconds}. */
    public static long loopTotalMillis() {
        return loopNanos.get() / 1_000_000L;
    }

    /** {@return the worst single game loop, in milliseconds}. */
    public static long worstLoopMillis() {
        return worstLoopNanos.get() / 1_000_000L;
    }

    /** {@return the total time spent inside updateDisplay while a loop was open, in milliseconds}. */
    public static long displayUpdateTotalMillis() {
        return displayUpdateNanos.get() / 1_000_000L;
    }

    /** {@return the total time spent inside the framebuffer blit while a loop was open, in milliseconds}. */
    public static long blitTotalMillis() {
        return blitNanos.get() / 1_000_000L;
    }

    /** {@return the total time spent inside the fps-limit sync while a loop was open, in milliseconds}. */
    public static long syncTotalMillis() {
        return syncNanos.get() / 1_000_000L;
    }

    /** {@return the span of the most recently closed loop, in milliseconds}. */
    public static long lastLoopMillis() {
        return lastLoopNanos / 1_000_000L;
    }

    /** {@return the tick time inside the most recently closed loop, in milliseconds}. */
    public static long lastLoopTickMillis() {
        return lastLoopTickNanos / 1_000_000L;
    }

    /** {@return the updateDisplay time inside the most recently closed loop, in milliseconds}. */
    public static long lastLoopDisplayMillis() {
        return lastLoopDisplayNanos / 1_000_000L;
    }

    /** {@return the blit time inside the most recently closed loop, in milliseconds}. */
    public static long lastLoopBlitMillis() {
        return lastLoopBlitNanos / 1_000_000L;
    }

    /** {@return the fps-sync time inside the most recently closed loop, in milliseconds}. */
    public static long lastLoopSyncMillis() {
        return lastLoopSyncNanos / 1_000_000L;
    }

    // Snapshots for summaryDelta: the readings the previous call ended at, so the next one reports the frames in
    // between rather than the run's average - which startup loading dominates and later measurements cannot use.
    // Nanoseconds, not milliseconds: the millisecond accumulators truncated each delta before it was divided, so a
    // 1.9 ms tick and a 1.0 ms tick both printed as "tickMean=1" and the KPI's warm window could not be split at all.
    private static long deltaTickCount, deltaTickNanos, deltaLoopCount, deltaLoopNanos, deltaDisplayNanos,
            deltaBlitNanos, deltaSyncNanos, deltaRenderNanos, deltaSchedNanos, deltaWrapperNanos,
            deltaToastNanos, deltaFmlNanos, deltaSchedDeferred, deltaSchedDeferEvents, deltaSchedDeferredDrainNanos;

    /**
     * {@return the loop's shares for the frames since the previous call}, which is the steady state: the run-wide
     * summary is an average over the loading phase too, and that phase's frames are long enough to hide the frame the
     * measurements are about.
     */
    public static synchronized String summaryDelta() {
        long tickCountNow = tickCount.get();
        long loopCountNow = loopCount.get();
        long tickNanosNow = tickNanos.get();
        long loopNanosNow = loopNanos.get();
        long displayNow = displayUpdateNanos.get();
        long blitNow = blitNanos.get();
        long syncNow = syncNanos.get();
        long renderNow = renderNanos.get();
        long schedNow = scheduledNanos.get();
        long wrapperNow = renderWrapperNanos.get();
        long toastNow = toastNanos.get();
        long fmlNow = fmlTickNanos.get();
        long deferredNow = scheduledTasksDeferredTotal.get();
        long deferEventsNow = scheduledBudgetDeferEvents.get();
        long deferredDrainNow = scheduledBudgetDeferredDrainNanos.get();
        long frames = loopCountNow - deltaLoopCount;
        long tickFrames = tickCountNow - deltaTickCount;
        String line = "frames=" + frames
                + " loopMean=" + meanMillis(loopNanosNow - deltaLoopNanos, frames)
                + " tickMean=" + meanMillis(tickNanosNow - deltaTickNanos, tickFrames)
                + " displayMean=" + meanMillis(displayNow - deltaDisplayNanos, frames)
                + " blitMean=" + meanMillis(blitNow - deltaBlitNanos, frames)
                + " syncMean=" + meanMillis(syncNow - deltaSyncNanos, frames)
                + " renderMean=" + meanMillis(renderNow - deltaRenderNanos, frames)
                + " schedMean=" + meanMillis(schedNow - deltaSchedNanos, frames)
                + " schedDeferred=" + (deferredNow - deltaSchedDeferred)
                + " schedDeferEvents=" + (deferEventsNow - deltaSchedDeferEvents)
                + " schedDeferredDrainMean=" + meanMillis(deferredDrainNow - deltaSchedDeferredDrainNanos,
                        deferEventsNow - deltaSchedDeferEvents)
                + " wrapperMean=" + meanMillis(wrapperNow - deltaWrapperNanos, frames)
                + " toastMean=" + meanMillis(toastNow - deltaToastNanos, frames)
                + " fmlMean=" + meanMillis(fmlNow - deltaFmlNanos, frames);
        deltaSchedDeferred = deferredNow;
        deltaSchedDeferEvents = deferEventsNow;
        deltaSchedDeferredDrainNanos = deferredDrainNow;
        deltaTickCount = tickCountNow;
        deltaLoopCount = loopCountNow;
        deltaTickNanos = tickNanosNow;
        deltaLoopNanos = loopNanosNow;
        deltaDisplayNanos = displayNow;
        deltaBlitNanos = blitNow;
        deltaSyncNanos = syncNow;
        deltaRenderNanos = renderNow;
        deltaSchedNanos = schedNow;
        deltaWrapperNanos = wrapperNow;
        deltaToastNanos = toastNow;
        deltaFmlNanos = fmlNow;
        return line;
    }

    /**
     * {@return the mean of one delta in milliseconds with two decimals}.
     * <p>
     * The integer {@link #mean} is right for the run-wide summary, whose numbers are tens of milliseconds; it is wrong
     * for the per-window delta, where the whole question is whether a 1.4 ms tick is 1.4 or 1.9. The delta is taken in
     * nanoseconds and only the printed value is rounded.
     */
    private static String meanMillis(long nanos, long count) {
        if (count <= 0L) {
            return "0.00";
        }
        return String.format(java.util.Locale.ROOT, "%.2f", nanos / (double) count / 1_000_000.0D);
    }

    private static long mean(long total, long count) {
        return count <= 0L ? 0L : total / count;
    }

    /** {@return one line for the fixture report: counts, totals, means and worsts for tick, loop and present}. */
    public static String summary() {
        long count = tickCount.get();
        long total = totalMillis();
        long mean = count == 0L ? 0L : total / count;
        long loops = loopCount.get();
        long loopTotal = loopTotalMillis();
        long loopMean = loops == 0L ? 0L : loopTotal / loops;
        long displayTotal = displayUpdateTotalMillis();
        long displayMean = loops == 0L ? 0L : displayTotal / loops;
        long blitTotal = blitTotalMillis();
        long blitMean = loops == 0L ? 0L : blitTotal / loops;
        long syncTotal = syncTotalMillis();
        long syncMean = loops == 0L ? 0L : syncTotal / loops;
        long renderTotal = renderNanos.get() / 1_000_000L;
        long renderMean = loops == 0L ? 0L : renderTotal / loops;
        long schedTotal = scheduledNanos.get() / 1_000_000L;
        long schedMean = loops == 0L ? 0L : schedTotal / loops;
        long schedCount = scheduledCount.get();
        long schedDeferred = scheduledTasksDeferredTotal.get();
        long schedDeferEvents = scheduledBudgetDeferEvents.get();
        long schedDeferredDrainTotal = scheduledBudgetDeferredDrainMillis();
        long schedDeferredDrainMean = schedDeferEvents == 0L ? 0L : schedDeferredDrainTotal / schedDeferEvents;
        long wrapperTotal = renderWrapperNanos.get() / 1_000_000L;
        long wrapperMean = loops == 0L ? 0L : wrapperTotal / loops;
        long toastTotal = toastNanos.get() / 1_000_000L;
        long toastMean = loops == 0L ? 0L : toastTotal / loops;
        long fmlTotal = fmlTickNanos.get() / 1_000_000L;
        long fmlMean = loops == 0L ? 0L : fmlTotal / loops;
        // The loop remainder after every named section: profiler sections, resize checks, the FPS counter,
        // FML render-tick hooks and everything else runGameLoop pays outside tick, render, the task drain and
        // the display path - the bucket a "frame gets faster but the interval does not" report needs named.
        long otherTotal = Math.max(0L, loopTotal - (total + displayTotal + blitTotal + syncTotal + renderTotal + schedTotal));
        long otherMean = loops == 0L ? 0L : otherTotal / loops;
        return "ticks=" + count + " tickMillisTotal=" + total + " tickMillisMean=" + mean
                + " tickMillisWorst=" + worstMillis()
                + " loops=" + loops + " loopMillisTotal=" + loopTotal + " loopMillisMean=" + loopMean
                + " loopMillisWorst=" + worstLoopMillis()
                + " displayUpdateMillisTotal=" + displayTotal + " displayUpdateMillisMean=" + displayMean
                + " blitMillisTotal=" + blitTotal + " blitMillisMean=" + blitMean
                + " syncMillisTotal=" + syncTotal + " syncMillisMean=" + syncMean
                + " renderMillisTotal=" + renderTotal + " renderMillisMean=" + renderMean
                + " scheduledTasks=" + schedCount + " scheduledMillisTotal=" + schedTotal
                + " scheduledMillisMean=" + schedMean
                + " scheduledTasksDeferred=" + schedDeferred
                + " scheduledBudgetDeferEvents=" + schedDeferEvents
                + " scheduledBudgetDeferredDrainMillisTotal=" + schedDeferredDrainTotal
                + " scheduledBudgetDeferredDrainMillisMean=" + schedDeferredDrainMean
                + " renderWrapperMillisTotal=" + wrapperTotal + " renderWrapperMillisMean=" + wrapperMean
                + " toastMillisTotal=" + toastTotal + " toastMillisMean=" + toastMean
                + " fmlTickMillisTotal=" + fmlTotal + " fmlTickMillisMean=" + fmlMean
                + " loopOtherMillisTotal=" + otherTotal + " loopOtherMillisMean=" + otherMean;
    }
}
