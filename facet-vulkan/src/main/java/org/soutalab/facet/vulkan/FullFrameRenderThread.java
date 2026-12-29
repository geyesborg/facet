package org.soutalab.facet.vulkan;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.locks.LockSupport;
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
    static final int OP_TEXTURE_PATCH_BATCH_END = 7;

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
        boolean hudBackFace;
        int hudBackFaceIndex;
        boolean hudNeedsClear;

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
        /** The atlas's mipmap reach and anisotropy when the pass was queued, see {@link #captureAtlas}. */
        int atlasMaxLod;
        float atlasAnisotropy;
        VulkanGlTexture lightmapTexture;

        // OP_HUD_COMPOSITE
        HudCacheTarget hudTarget;
        int hudFrontFace;

        // No op carries the frame's flip: an op is captured mid-frame and cannot know the direction of
        // the image its frame will draw into. The packet does carry it: a packet is created at the
        // frame's head decision point, after the frame's borrow was ensured and latched, so the
        // direction it holds is the frame's own decided direction (#2087), and replay reads the
        // packet's value through the recording it draws into
        // (FrameCoordinator.mainTargetFlipLatched).

        // OP_TEXTURE_PATCH_BATCH_END
        VulkanGlTexture patchTexture;
        VulkanGlTexture.DeferredPatchBatch patchBatch;

        Op(int kind) {
            this.kind = kind;
        }

        /**
         * Takes the atlas together with the sampler state the game has set on it now. The game turns the
         * atlas's mipmaps off and on again around items and per terrain layer, and the mirror follows only
         * when a draw looks the texture up: after the last item of a frame it still says "no mipmaps", so
         * it is confirmed against the record first. By the time the worker replays the pass the client may
         * be inside another draw, and a later read would give this pass that draw's state.
         */
        void captureAtlas(VulkanGlTexture atlas, int atlasGlId) {
            if (atlas != null) {
                atlas.confirmSamplerStateFromRecord(atlasGlId);
            }
            this.atlasTexture = atlas;
            this.atlasMaxLod = atlas == null ? 0 : atlas.samplerMaxLod();
            this.atlasAnisotropy = atlas == null ? SamplerAnisotropy.DISABLED : atlas.effectiveAnisotropy();
        }
    }

    static final class DeferredFramePacket {
        final long frameId;
        final int slot;
        /**
         * The frame's borrowed-present flip direction, captured on the client at packet creation
         * from the frame-head latch (#2087): the borrow for this frame is decided at its head,
         * before the packet exists. The worker replays this packet one frame behind the client,
         * so the latch's shared recording value may already carry the next frame's direction by
         * replay time; the packet's own value is the only read that cannot cross frames.
         */
        final boolean flip;
        /** This packet's entry in {@link QueuedFrameHolds}, or 0 when nothing waits for it. */
        long hold;
        final ArrayList<Op> ops = new ArrayList<>(16);
        final Consumer<DeferredFramePacket> executor;
        boolean hasFinishAndPresent;
        boolean lane1CullHoisted;

        DeferredFramePacket(long frameId, int slot, Consumer<DeferredFramePacket> executor) {
            this(frameId, slot, executor, false);
        }

        DeferredFramePacket(long frameId, int slot, Consumer<DeferredFramePacket> executor, boolean flip) {
            this.frameId = frameId;
            this.slot = slot;
            this.executor = executor;
            this.flip = flip;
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

    private static final int RING_SIZE = 8;
    private static final int RING_MASK = RING_SIZE - 1;
    private static final long WORKER_SPIN_NANOS = 800_000L;
    private static final int FAILURE_REPORT_LIMIT = 3;

    private final DeferredFramePacket[] ring = new DeferredFramePacket[RING_SIZE];
    private final AtomicIntegerArray slotOwned = new AtomicIntegerArray(FrameSubmissionScheduler.FRAME_SLOTS);
    private volatile long tail;
    private volatile long head;
    private volatile Thread worker;
    private volatile boolean workerParked;
    private volatile Thread producerWaitingThread;
    private volatile boolean closed;
    /** Set by {@link #closeAbandoningQueued()}: packets still queued are dropped unexecuted, holds let go. */
    private volatile boolean abandoned;
    /**
     * Serializes a submit's publish decision with the lifecycle flags: a packet is either in the ring
     * before {@link #closed} or {@link #abandoned} moves (the worker is still responsible for it), or the
     * submit sees the flags under this lock and disposes of the packet itself instead of publishing it
     * to a worker that has already exited.
     */
    private final Object lifecycleLock = new Object();
    private volatile Throwable lastError;
    private int failuresReported;

    long packetsSubmitted;
    volatile long packetsExecuted;
    long midFrameBailouts;
    long awaitIdleCalls;
    long slotBackpressureWaits;
    volatile long workerBusyNanos;
    volatile long animPacketsExecuted;

    boolean isSlotOwnedByWorker(int slot) {
        if (slot < 0 || slot >= this.slotOwned.length()) {
            return false;
        }
        return this.slotOwned.get(slot) != 0;
    }

    void awaitSlotAvailable(int slot) {
        if (slot < 0 || slot >= this.slotOwned.length() || this.slotOwned.get(slot) == 0) {
            return;
        }
        boolean waited = false;
        int spins = 0;
        while (!this.closed && this.slotOwned.get(slot) != 0) {
            if (!waited) {
                this.slotBackpressureWaits++;
                waited = true;
            }
            if (++spins < 64) {
                Thread.onSpinWait();
                continue;
            }
            this.producerWaitingThread = Thread.currentThread();
            if (!this.closed && this.slotOwned.get(slot) != 0) {
                LockSupport.parkNanos(5_000_000L);
            }
            this.producerWaitingThread = null;
            if (Thread.interrupted()) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    void submit(DeferredFramePacket packet) {
        if (packet == null) {
            return;
        }
        if (this.abandoned) {
            // Dropped unexecuted, like the packets the ring sweep dropped in closeAbandoningQueued:
            // the closed branch below would replay the packet inline on the caller's thread, into a
            // device that has stopped making progress. Only the hold is let go.
            finishPatchBatchesOfDropped(packet);
            QueuedFrameHolds.close(packet.hold);
            packet.hold = 0L;
            return;
        }
        if (this.closed) {
            try {
                packet.executor.accept(packet);
            } finally {
                QueuedFrameHolds.close(packet.hold);
            }
            return;
        }
        Thread w = this.worker;
        if (w == null) {
            w = ensureWorkerStarted();
        }
        long t = this.tail;
        int limit = packet.slot < 0 ? (RING_SIZE - 1) : MAX_IN_FLIGHT;
        if ((t - this.head) >= limit) {
            boolean waited = false;
            int spins = 0;
            while (!this.closed && (t - this.head) >= limit) {
                if (!waited) {
                    this.slotBackpressureWaits++;
                    waited = true;
                }
                if (++spins < 64) {
                    Thread.onSpinWait();
                    continue;
                }
                this.producerWaitingThread = Thread.currentThread();
                if (!this.closed && (t - this.head) >= limit) {
                    LockSupport.parkNanos(5_000_000L);
                }
                this.producerWaitingThread = null;
                if (Thread.interrupted()) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (packet.slot >= 0 && packet.slot < this.slotOwned.length()) {
            if (this.slotOwned.get(packet.slot) != 0) {
                awaitSlotAvailable(packet.slot);
            }
            this.slotOwned.set(packet.slot, 1);
        }
        // The publish decision is taken under the lifecycle lock, against the flags as they are now:
        // the checks above raced any close() or abandon running on another thread, and a packet
        // published after the worker exited is a packet nobody drains - its hold and its patch
        // batches would wait for good. Under the lock the packet is either in the ring before the
        // flags move (the worker is still responsible for it), or it is disposed of here.
        boolean executeInline = false;
        synchronized (this.lifecycleLock) {
            if (this.abandoned) {
                finishPatchBatchesOfDropped(packet);
                QueuedFrameHolds.close(packet.hold);
                packet.hold = 0L;
                if (packet.slot >= 0 && packet.slot < this.slotOwned.length()) {
                    this.slotOwned.set(packet.slot, 0);
                }
                return;
            }
            if (this.closed) {
                executeInline = true;
            } else {
                long publishTail = this.tail;
                this.ring[(int) (publishTail & RING_MASK)] = packet;
                this.packetsSubmitted++;
                this.tail = publishTail + 1L;
                if (this.workerParked) {
                    LockSupport.unpark(w);
                }
            }
        }
        if (executeInline) {
            try {
                packet.executor.accept(packet);
            } finally {
                QueuedFrameHolds.close(packet.hold);
                if (packet.slot >= 0 && packet.slot < this.slotOwned.length()) {
                    this.slotOwned.set(packet.slot, 0);
                }
            }
        }
    }

    void awaitIdle() {
        this.awaitIdleCalls++;
        awaitIdleQuiet();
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

    boolean isIdle() {
        return this.head == this.tail;
    }

    boolean isCurrentThreadWorker() {
        return Thread.currentThread() == this.worker;
    }

    void close() {
        awaitIdleQuiet();
        synchronized (this.lifecycleLock) {
            this.closed = true;
        }
        Thread toJoin = this.worker;
        if (toJoin != null) {
            LockSupport.unpark(toJoin);
        }
        if (toJoin != null && toJoin != Thread.currentThread()) {
            try {
                toJoin.join(5000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Closes this thread for a teardown that cannot wait for the worker: the device has stopped making
     * progress, so the packet the worker is replaying may never finish, and replaying the ones queued
     * behind it is out of the question. Queued packets are dropped unexecuted and their queued-frame
     * holds are let go - by the worker itself where it can (it checks {@link #abandoned} before every
     * packet), or by the ring sweep here when the join gives up on a worker that never came back. The
     * packet the worker is executing keeps its hold; the worker lets it go if it ever returns. Nothing
     * here touches the device.
     */
    void closeAbandoningQueued() {
        synchronized (this.lifecycleLock) {
            this.abandoned = true;
            this.closed = true;
        }
        Thread toJoin = this.worker;
        if (toJoin != null) {
            LockSupport.unpark(toJoin);
        }
        if (toJoin != null && toJoin != Thread.currentThread()) {
            try {
                toJoin.join(5000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        for (long queued = this.head; queued < this.tail; queued++) {
            int idx = (int) (queued & RING_MASK);
            DeferredFramePacket packet = this.ring[idx];
            this.ring[idx] = null;
            if (packet != null) {
                finishPatchBatchesOfDropped(packet);
                QueuedFrameHolds.close(packet.hold);
                packet.hold = 0L;
                if (packet.slot >= 0 && packet.slot < this.slotOwned.length()) {
                    this.slotOwned.set(packet.slot, 0);
                }
            }
        }
    }

    /**
     * Runs the one piece of a packet's bookkeeping that is not replay work, for a packet that is
     * being dropped unexecuted. A texture patch batch counts as pending from the moment it is
     * queued (FrameCoordinator.submitAsyncTexturePatchBatch), and the count is let go only when
     * the batch-end op runs - the executor does it in a finally, so even a refused batch end is
     * accounted. A dropped packet never runs the op, and the texture's waiters spin on the count
     * for good (VulkanGlTexture.awaitPendingAsyncPatchBatches), so every drop path settles the
     * count here instead.
     */
    private static void finishPatchBatchesOfDropped(DeferredFramePacket packet) {
        for (Op op : packet.ops) {
            if (op.patchTexture != null) {
                op.patchTexture.noteAsyncPatchBatchFinished();
            }
        }
    }

    private void awaitIdleQuiet() {
        int spins = 0;
        while (this.head != this.tail) {
            if (++spins < 64) {
                Thread.onSpinWait();
                continue;
            }
            this.producerWaitingThread = Thread.currentThread();
            if (this.head != this.tail) {
                LockSupport.parkNanos(5_000_000L);
            }
            this.producerWaitingThread = null;
            if (Thread.interrupted()) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    String describe() {
        return "fullFrameAsync[enabled=" + ENABLED
                + " submitted=" + this.packetsSubmitted
                + " executed=" + this.packetsExecuted
                + " anim=" + this.animPacketsExecuted
                + " bailouts=" + this.midFrameBailouts
                + " awaitIdle=" + this.awaitIdleCalls
                + " backpressure=" + this.slotBackpressureWaits
                + " workerMs=" + (this.workerBusyNanos / 1_000_000L)
                + "]";
    }

    private synchronized Thread ensureWorkerStarted() {
        Thread existing = this.worker;
        if (existing != null) {
            return existing;
        }
        Thread t = new Thread(this::runLoop, "Facet-FullFrameRender");
        t.setDaemon(true);
        t.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 1));
        this.worker = t;
        t.start();
        return t;
    }

    /** The rest of the frame is lost here, and a caller that catches the rethrow may not say why. */
    private void reportFailure(DeferredFramePacket packet, Throwable failure) {
        if (this.failuresReported >= FAILURE_REPORT_LIMIT) {
            return;
        }
        this.failuresReported++;
        System.err.println("[Facet] FACET_FRAME_WORKER_FAILED frame=" + packet.frameId + " slot=" + packet.slot
                + " ops=" + packet.ops.size());
        failure.printStackTrace();
    }

    private void runLoop() {
        long currentHead = this.head;
        while (true) {
            if (this.tail == currentHead) {
                if (this.closed) {
                    return;
                }
                long spinStart = System.nanoTime();
                int iter = 0;
                while (this.tail == currentHead && !this.closed) {
                    Thread.onSpinWait();
                    if ((++iter & 63) == 0 && (System.nanoTime() - spinStart) >= WORKER_SPIN_NANOS) {
                        this.workerParked = true;
                        if (this.tail == currentHead && !this.closed) {
                            LockSupport.park();
                        }
                        this.workerParked = false;
                        spinStart = System.nanoTime();
                    }
                }
                if (this.tail == currentHead && this.closed) {
                    return;
                }
            }
            int idx = (int) (currentHead & RING_MASK);
            DeferredFramePacket packet = this.ring[idx];
            this.ring[idx] = null;
            if (packet == null) {
                // Swept by closeAbandoningQueued while this worker was stuck in an earlier packet:
                // the sweep already let the packet's hold go, so there is nothing to execute or close.
                currentHead++;
                this.head = currentHead;
                Thread waiter = this.producerWaitingThread;
                if (waiter != null) {
                    LockSupport.unpark(waiter);
                }
                continue;
            }
            long started = System.nanoTime();
            Throwable caught = null;
            boolean dropped = this.abandoned;
            if (dropped) {
                // Dropped unexecuted for a stalled teardown (see closeAbandoningQueued): dropped is
                // one of the ends QueuedFrameHolds documents for an open frame, and the close below
                // lets its hold go. Nothing is replayed into a device that stopped making progress.
                finishPatchBatchesOfDropped(packet);
            } else {
                try {
                    packet.executor.accept(packet);
                } catch (Throwable error) {
                    caught = error;
                }
            }
            // A no-op when the coordinator took the hold over to keep it until the commands are submitted. Before the
            // head moves, so whoever waits for this thread to be idle finds the held retirements done.
            QueuedFrameHolds.close(packet.hold);
            long elapsed = System.nanoTime() - started;
            if (packet.slot >= 0 && packet.slot < this.slotOwned.length()) {
                this.slotOwned.set(packet.slot, 0);
            }
            if (!dropped) {
                this.packetsExecuted++;
            }
            this.workerBusyNanos += elapsed;
            if (caught != null) {
                reportFailure(packet, caught);
            }
            if (caught != null && this.lastError == null) {
                this.lastError = caught;
            }
            currentHead++;
            this.head = currentHead;
            Thread waiter = this.producerWaitingThread;
            if (waiter != null) {
                LockSupport.unpark(waiter);
            }
        }
    }
}
