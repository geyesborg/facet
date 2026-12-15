package org.soutalab.facet.vulkan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.vulkan.hud.HudCacheTarget;
import org.soutalab.facet.vulkan.terrain.lane1.LightGridBuilder;

/**
 * Wave 15 (Step 3 — Full-Frame Pipelined Render Thread): dedicated single-thread FIFO render
 * worker that decouples ALL steady-state Vanilla Vulkan command-buffer recording
 * ({@code beginFrame}, acquire/release barriers, Lane 1 compute cull + terrain passes, Lane 2
 * immediate groups, pre-hand Hi-Z, HUD composite, {@code vkEndCommandBuffer},
 * {@code vkQueueSubmit}, {@code vkQueuePresentKHR}) off the Minecraft client thread.
 * <p>
 * The MC client thread appends lightweight {@link Op} records into a per-frame
 * {@link DeferredFramePacket} and hands the packet off at {@code presentFrameBody()}, immediately
 * returning to advance to Frame N+1 while this worker records and submits Frame N in parallel.
 * <p>
 * Backpressure is bounded to {@link #MAX_IN_FLIGHT} (= {@code FRAME_SLOTS - 1 = 2}) packets so
 * the producer, worker, and GPU always operate on disjoint frame slots. Any non-steady-state
 * boundary (mod FBO, HUD cache rebuild, ShaderPack, resize, readback, {@code settleGpu}, close)
 * drains the queue via {@link #awaitIdle()} for lossless fallback.
 */
final class FullFrameRenderThread {

    static final boolean ENABLED =
            FacetDebugFlags.probeBool("facet.vulkan.fullFrameAsyncRender", true);

    static final int MAX_IN_FLIGHT = Math.max(1, FrameSubmissionScheduler.FRAME_SLOTS - 1);

    static final int OP_CLEAR_AND_DRAW_GROUPS = 1;
    static final int OP_LANE1_PREPARE_AND_CULL = 2;
    static final int OP_LANE1_PASS = 3;
    static final int OP_PRE_HAND_HIZ = 4;
    static final int OP_HUD_COMPOSITE = 5;
    static final int OP_FINISH_AND_PRESENT = 6;

    static final class Op {
        final int kind;

        // OP_CLEAR_AND_DRAW_GROUPS
        FramebufferClearState clearStateSnapshot;
        GlsmFrameState.PendingClear glsmClearSnapshot;
        boolean hasGlsmClearSnapshot;
        QueuedClear deferredMainPreClear;
        ArrayList<ImmediateGroup> groups;
        long targetIdentity;
        int targetWidth;
        int targetHeight;
        int windowTrigger;
        boolean isPreflush;

        // OP_LANE1_PREPARE_AND_CULL
        float[] projection;
        float[] modelView;
        double cameraX;
        double cameraY;
        double cameraZ;
        float fogR;
        float fogG;
        float fogB;
        float fogStart;
        float fogEnd;
        float fogDensity;
        boolean fogEnabled;
        List<LightGridBuilder.PointLight> lights;

        // OP_LANE1_PASS
        TerrainPassKind terrainKind;
        int layerOrdinal;
        VulkanGlTexture atlasTexture;
        VulkanGlTexture lightmapTexture;

        // OP_HUD_COMPOSITE
        HudCacheTarget hudTarget;
        int hudFrontFace;

        Op(int kind) {
            this.kind = kind;
        }
    }

    static final class DeferredFramePacket {
        final long frameId;
        final int slot;
        final ArrayList<Op> ops = new ArrayList<>(16);
        final Consumer<DeferredFramePacket> executor;
        boolean hasFinishAndPresent;
        boolean lane1CullHoisted;

        DeferredFramePacket(long frameId, int slot, Consumer<DeferredFramePacket> executor) {
            this.frameId = frameId;
            this.slot = slot;
            this.executor = executor;
        }

        void addOp(Op op) {
            this.ops.add(op);
            if (op.kind == OP_FINISH_AND_PRESENT) {
                this.hasFinishAndPresent = true;
            }
        }

        boolean isEmpty() {
            return this.ops.isEmpty();
        }
    }

    private final ArrayDeque<DeferredFramePacket> queue = new ArrayDeque<>(MAX_IN_FLIGHT + 1);
    private final boolean[] slotOwnedByWorker = new boolean[FrameSubmissionScheduler.FRAME_SLOTS];
    private Thread worker;
    private boolean workerBusy;
    private boolean workerWaiting;
    private int producerWaiters;
    private volatile boolean closed;
    private volatile Throwable lastError;

    long packetsSubmitted;
    long packetsExecuted;
    long midFrameBailouts;
    long awaitIdleCalls;
    long slotBackpressureWaits;
    long workerBusyNanos;

    synchronized boolean isSlotOwnedByWorker(int slot) {
        if (slot < 0 || slot >= this.slotOwnedByWorker.length) {
            return false;
        }
        return this.slotOwnedByWorker[slot];
    }

    synchronized void awaitSlotAvailable(int slot) {
        if (slot < 0 || slot >= this.slotOwnedByWorker.length) {
            return;
        }
        boolean waited = false;
        while (!this.closed && this.slotOwnedByWorker[slot]) {
            if (!waited) {
                this.slotBackpressureWaits++;
                waited = true;
            }
            this.producerWaiters++;
            try {
                this.wait(5L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } finally {
                this.producerWaiters--;
            }
        }
    }

    synchronized void submit(DeferredFramePacket packet) {
        if (packet == null) {
            return;
        }
        if (this.closed) {
            packet.executor.accept(packet);
            return;
        }
        ensureWorkerStartedLocked();
        boolean waited = false;
        while (!this.closed && (this.queue.size() + (this.workerBusy ? 1 : 0)) >= MAX_IN_FLIGHT) {
            if (!waited) {
                this.slotBackpressureWaits++;
                waited = true;
            }
            this.producerWaiters++;
            try {
                this.wait(5L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } finally {
                this.producerWaiters--;
            }
        }
        if (packet.slot >= 0 && packet.slot < this.slotOwnedByWorker.length) {
            while (!this.closed && this.slotOwnedByWorker[packet.slot]) {
                this.producerWaiters++;
                try {
                    this.wait(5L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                } finally {
                    this.producerWaiters--;
                }
            }
            this.slotOwnedByWorker[packet.slot] = true;
        }
        this.queue.addLast(packet);
        this.packetsSubmitted++;
        if (this.workerWaiting) {
            this.notifyAll();
        }
    }

    synchronized void awaitIdle() {
        this.awaitIdleCalls++;
        while (!this.queue.isEmpty() || this.workerBusy) {
            this.producerWaiters++;
            try {
                this.wait(5L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } finally {
                this.producerWaiters--;
            }
        }
        Throwable error = this.lastError;
        this.lastError = null;
        if (error instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (error instanceof Error err) {
            throw err;
        }
        if (error != null) {
            throw new IllegalStateException("FullFrameRenderThread failed", error);
        }
    }

    synchronized boolean isIdle() {
        return this.queue.isEmpty() && !this.workerBusy;
    }

    boolean isCurrentThreadWorker() {
        return Thread.currentThread() == this.worker;
    }

    void close() {
        Thread toJoin;
        synchronized (this) {
            while (!this.queue.isEmpty() || this.workerBusy) {
                try {
                    this.wait(5L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            this.closed = true;
            this.notifyAll();
            toJoin = this.worker;
        }
        if (toJoin != null && toJoin != Thread.currentThread()) {
            try {
                toJoin.join(5000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    synchronized String describe() {
        return "fullFrameAsync[enabled=" + ENABLED
                + " submitted=" + this.packetsSubmitted
                + " executed=" + this.packetsExecuted
                + " bailouts=" + this.midFrameBailouts
                + " awaitIdle=" + this.awaitIdleCalls
                + " backpressure=" + this.slotBackpressureWaits
                + " workerMs=" + (this.workerBusyNanos / 1_000_000L)
                + "]";
    }

    private void ensureWorkerStartedLocked() {
        if (this.worker != null) {
            return;
        }
        Thread t = new Thread(this::runLoop, "Facet-FullFrameRender");
        t.setDaemon(true);
        t.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 1));
        this.worker = t;
        t.start();
    }

    private void runLoop() {
        DeferredFramePacket finished = null;
        long finishedElapsed = 0L;
        Throwable finishedError = null;
        while (true) {
            DeferredFramePacket packet;
            synchronized (this) {
                if (finished != null) {
                    if (finished.slot >= 0 && finished.slot < this.slotOwnedByWorker.length) {
                        this.slotOwnedByWorker[finished.slot] = false;
                    }
                    this.workerBusy = false;
                    this.packetsExecuted++;
                    this.workerBusyNanos += finishedElapsed;
                    if (finishedError != null && this.lastError == null) {
                        this.lastError = finishedError;
                    }
                    if (this.producerWaiters > 0) {
                        this.notifyAll();
                    }
                    finished = null;
                    finishedError = null;
                }
                while (this.queue.isEmpty() && !this.closed) {
                    this.workerWaiting = true;
                    try {
                        this.wait();
                    } catch (InterruptedException interrupted) {
                        if (this.closed) {
                            return;
                        }
                    } finally {
                        this.workerWaiting = false;
                    }
                }
                if (this.queue.isEmpty() && this.closed) {
                    return;
                }
                packet = this.queue.pollFirst();
                this.workerBusy = true;
            }
            long started = System.nanoTime();
            Throwable caught = null;
            try {
                packet.executor.accept(packet);
            } catch (Throwable t) {
                caught = t;
            } finally {
                finished = packet;
                finishedElapsed = System.nanoTime() - started;
                finishedError = caught;
            }
        }
    }
}
