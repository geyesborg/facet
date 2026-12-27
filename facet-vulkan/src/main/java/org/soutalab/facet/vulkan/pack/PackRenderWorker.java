/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.facet.vulkan.VulkanContext;
import org.soutalab.facet.vulkan.terrain.lane1.PipelineOverlapTimings;
import org.soutalab.facet.vulkan.terrain.lane1.SnapshotPackTerrainDriver;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainDrawStage;

import java.nio.LongBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.LockSupport;

/**
 * Dedicated Render Worker Thread for Stage 1 {@code packRecord} pipelining (default OFF behind
 * {@code -Dfacet.debug.probes=facet.vulkan.packWorkerStage1}).
 *
 * <p>Uses a single-producer/single-consumer (SPSC) ring buffer to hand immutable
 * {@link PackWorkerPacket} instances from the main thread to the dedicated daemon worker thread
 * ({@code Facet-Pack-Worker}). The worker exclusively owns {@link PackFrameExecutor} recording
 * and its own per-slot primary {@code VkCommandPool} + auxiliary splice buffers (P-1), never
 * touches {@link PackFrameSink} during recording (P-2), reads terrain exclusively from
 * {@link SnapshotPackTerrainDriver} (P-3), uses frozen {@link PackDepthSeedSnapshot} (P-4), and
 * runs against a sealed {@link PackTextures} with zero synchronous {@code submitAndWait} (P-5).
 *
 * <p>The recording backend is abstracted behind {@link RecorderBackend} so device-free CPU
 * contract tests can exercise the production SPSC queue, worker thread ownership
 * assertion, P-1..P-5 invariants, and {@link PipelineOverlapTimings} math without a physical GPU.
 */
public final class PackRenderWorker implements AutoCloseable {

    private static final int QUEUE_CAPACITY = 16; // power of two
    private static final int QUEUE_MASK = QUEUE_CAPACITY - 1;

    /** Recording backend executed exclusively on the {@code Facet-Pack-Worker} thread. */
    public interface RecorderBackend extends AutoCloseable {
        /**
         * Records one full pack frame for {@code packet} on the worker thread and returns a
         * {@link PackFrameBracket.RecordingOutcome}.
         */
        PackFrameBracket.RecordingOutcome recordFrame(PackWorkerPacket packet, Thread workerThread);

        @Override
        default void close() {
        }
    }

    /** Lock-free completion ticket returned to the main thread on {@link #submit}. */
    public static final class Ticket {
        private final PackWorkerPacket packet;
        private final Lane2CaptureSession capture;
        private final AtomicReference<PackFrameBracket.RecordingOutcome> result =
                new AtomicReference<>();
        private final AtomicReference<Thread> waiter = new AtomicReference<>();

        Ticket(PackWorkerPacket packet) {
            this.packet = packet;
            this.capture = packet.environment.lane2() instanceof PackLane2Windows windows
                    ? windows.session() : null;
        }

        public PackWorkerPacket packet() {
            return packet;
        }

        public boolean isDone() {
            return result.get() != null;
        }

        void complete(PackFrameBracket.RecordingOutcome outcome) {
            if (capture != null) {
                capture.endRecording();
            }
            result.set(outcome);
            Thread t = waiter.getAndSet(null);
            if (t != null) {
                LockSupport.unpark(t);
            }
        }

        /** Awaits completion with spin-then-park to minimize wakeup latency on the frame path. */
        public PackFrameBracket.RecordingOutcome await() {
            PackFrameBracket.RecordingOutcome o = result.get();
            if (o != null) {
                return o;
            }
            for (int spin = 0; spin < 256; spin++) {
                Thread.onSpinWait();
                o = result.get();
                if (o != null) {
                    return o;
                }
            }
            Thread current = Thread.currentThread();
            waiter.set(current);
            try {
                while ((o = result.get()) == null) {
                    LockSupport.parkNanos(50_000L);
                    if (Thread.interrupted()) {
                        Thread.currentThread().interrupt();
                        return new PackFrameBracket.RecordingOutcome(
                                packet.frameId, packet.frameSlot, false, false,
                                PackCommandBatch.empty(packet.frameId, packet.frameSlot),
                                new InterruptedException("PackRenderWorker await interrupted"),
                                0L, 0L);
                    }
                }
                return o;
            } finally {
                waiter.set(null);
            }
        }
    }

    private final RecorderBackend backend;
    private final AtomicReferenceArray<Ticket> ring = new AtomicReferenceArray<>(QUEUE_CAPACITY);
    private final AtomicLong producerIndex = new AtomicLong();
    private final AtomicLong consumerIndex = new AtomicLong();
    private volatile Ticket lastSubmittedTicket;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread workerThread;

    public PackRenderWorker(RecorderBackend backend) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.workerThread = new Thread(this::workerLoop, "Facet-Pack-Worker");
        this.workerThread.setDaemon(true);
        this.workerThread.start();
    }

    /** Returns the dedicated worker thread (used to bind {@link PackFrameExecutor} ownership). */
    public Thread workerThread() {
        return workerThread;
    }

    /** Submits an immutable packet to the pack worker thread. */
    public Ticket submit(PackWorkerPacket packet) {
        Objects.requireNonNull(packet, "packet");
        if (closed.get()) {
            throw new IllegalStateException("PackRenderWorker is closed");
        }
        Ticket ticket = new Ticket(packet);
        long prod = producerIndex.get();
        while (prod - consumerIndex.get() >= QUEUE_CAPACITY) {
            Thread.onSpinWait();
            if (closed.get()) {
                throw new IllegalStateException("PackRenderWorker closed while enqueuing");
            }
        }
        int slot = (int) (prod & QUEUE_MASK);
        // Shutdown must never strand a retained capture after the consumer exits.
        synchronized (closed) {
            if (closed.get()) {
                throw new IllegalStateException("PackRenderWorker closed while enqueuing");
            }
            if (ticket.capture != null) {
                ticket.capture.beginRecording();
            }
            lastSubmittedTicket = ticket;
            ring.set(slot, ticket);
            producerIndex.lazySet(prod + 1L);
        }
        LockSupport.unpark(workerThread);
        return ticket;
    }

    /** Waits until all previously submitted pack frames have finished recording on the worker. */
    public void drain() {
        Ticket t = lastSubmittedTicket;
        if (t != null) {
            t.await();
        }
    }

    /**
     * Joins a submitted ticket and records overlap telemetry into {@link PipelineOverlapTimings}.
     */
    public static PackFrameBracket.RecordingOutcome awaitAndRecordOverlap(
            Ticket ticket, long mainStartNanos, long mainEndNanos) {
        long joinStart = System.nanoTime();
        PackFrameBracket.RecordingOutcome outcome = ticket.await();
        long joinWait = System.nanoTime() - joinStart;
        if (outcome.workerStartNanos() != 0L && outcome.workerEndNanos() >= outcome.workerStartNanos()) {
            PipelineOverlapTimings.global().record(
                    outcome.frameId(),
                    mainStartNanos, mainEndNanos,
                    outcome.workerStartNanos(), outcome.workerEndNanos(),
                    joinWait,
                    PipelineOverlapTimings.enabled());
        }
        return outcome;
    }

    private void workerLoop() {
        try {
            while (true) {
                long cons = consumerIndex.get();
                if (cons < producerIndex.get()) {
                    int slot = (int) (cons & QUEUE_MASK);
                    Ticket ticket = ring.getAndSet(slot, null);
                    consumerIndex.lazySet(cons + 1L);
                    if (ticket != null) {
                        executeTicket(ticket);
                    }
                    continue;
                }
                // Re-read the producer index after seeing shutdown. A final
                // publish can occur between the empty check and the close.
                if (closed.get() && cons == producerIndex.get()) {
                    break;
                }
                LockSupport.parkNanos(100_000L);
            }
        } finally {
            try {
                backend.close();
            } catch (Throwable ignored) {
                // Best-effort cleanup on worker exit.
            }
        }
    }

    private void executeTicket(Ticket ticket) {
        PackWorkerPacket packet = ticket.packet();
        long start = System.nanoTime();
        try {
            PackFrameBracket.RecordingOutcome raw = backend.recordFrame(packet, workerThread);
            long end = System.nanoTime();
            long wStart = raw.workerStartNanos() != 0L ? raw.workerStartNanos() : start;
            long wEnd = raw.workerEndNanos() >= wStart ? raw.workerEndNanos() : end;
            ticket.complete(new PackFrameBracket.RecordingOutcome(
                    packet.frameId,
                    packet.frameSlot,
                    raw.recorded(),
                    raw.finalCompleted(),
                    raw.commandBatch(),
                    raw.fatalError(),
                    wStart,
                    wEnd));
        } catch (Throwable t) {
            long end = System.nanoTime();
            ticket.complete(new PackFrameBracket.RecordingOutcome(
                    packet.frameId,
                    packet.frameSlot,
                    false,
                    false,
                    PackCommandBatch.empty(packet.frameId, packet.frameSlot),
                    t,
                    start,
                    end));
        }
    }

    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        boolean stopping;
        synchronized (closed) {
            stopping = closed.compareAndSet(false, true);
        }
        if (stopping) {
            LockSupport.unpark(workerThread);
            try {
                workerThread.join(2000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Real Vulkan primary command-buffer batch backend owned exclusively by
     * {@code Facet-Pack-Worker}. Allocates one {@code VkCommandPool} per frame-in-flight slot
     * and up to {@value #MAX_SEGMENTS_PER_SLOT} primary command buffers per slot so fullscreen
     * chain splices (P-1) stay completely worker-local without calling
     * {@code FrameCoordinator.spliceExternalPrimary}.
     */
    public static final class VulkanPrimaryBatchBackend implements RecorderBackend {

        private static final int MAX_SEGMENTS_PER_SLOT = 8;

        private final VulkanContext context;
        private final PackFrameExecutor executor;
        private final TerrainDrawStage.DrawSink terrainDrawSink;
        private final TerrainDrawStage.IndirectDrawSink terrainIndirectSink;
        private final int frameSlots;
        // Worker-thread only: one driver rebound to each packet's snapshot via
        // SnapshotPackTerrainDriver.rebind, so its sweep/packed scratch is not
        // reallocated per pack frame (#1822). The sinks are backend-final, so
        // only the snapshot ever changes between frames.
        private SnapshotPackTerrainDriver reusableSnapshotDriver;
        // Worker-thread only: one splice cursor rebound to each recorded frame via
        // PackSegmentSpliceCursor.beginFrame, so the per-frame holder arrays and the
        // capturing splice lambda are not reallocated per pack frame (#1822).
        private static final PackSegmentSpliceCursor.SegmentOps SEGMENT_OPS =
                new PackSegmentSpliceCursor.SegmentOps() {
                    @Override
                    public void endPrimary(VkCommandBuffer cmd) {
                        VulkanPrimaryBatchBackend.endPrimary(cmd);
                    }

                    @Override
                    public void beginPrimary(VkCommandBuffer cmd) {
                        VulkanPrimaryBatchBackend.beginPrimary(cmd);
                    }
                };
        private final PackSegmentSpliceCursor spliceCursor = new PackSegmentSpliceCursor(SEGMENT_OPS);
        private final long[] commandPools;
        private final VkCommandBuffer[][] primarySegments;
        private boolean poolsInitialized;

        public VulkanPrimaryBatchBackend(
                VulkanContext context,
                PackFrameExecutor executor,
                TerrainDrawStage.DrawSink terrainDrawSink,
                int frameSlots) {
            this(context, executor, terrainDrawSink, null, frameSlots);
        }

        public VulkanPrimaryBatchBackend(
                VulkanContext context,
                PackFrameExecutor executor,
                TerrainDrawStage.DrawSink terrainDrawSink,
                TerrainDrawStage.IndirectDrawSink terrainIndirectSink,
                int frameSlots) {
            this.context = Objects.requireNonNull(context, "context");
            this.executor = Objects.requireNonNull(executor, "executor");
            this.terrainDrawSink = terrainDrawSink;
            this.terrainIndirectSink = terrainIndirectSink;
            this.frameSlots = Math.max(1, frameSlots);
            this.commandPools = new long[this.frameSlots];
            this.primarySegments = new VkCommandBuffer[this.frameSlots][MAX_SEGMENTS_PER_SLOT];
        }

        private void ensurePools() {
            if (poolsInitialized) {
                return;
            }
            VkDevice device = context.device();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer pPool = stack.mallocLong(1);
                PointerBuffer pCmds = stack.mallocPointer(MAX_SEGMENTS_PER_SLOT);
                for (int s = 0; s < frameSlots; s++) {
                    VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack)
                            .sType$Default()
                            .queueFamilyIndex(context.queueFamilyIndex())
                            .flags(VK10.VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT);
                    int res = VK10.vkCreateCommandPool(device, poolInfo, null, pPool);
                    if (res != VK10.VK_SUCCESS) {
                        throw new IllegalStateException("PackRenderWorker vkCreateCommandPool failed: " + res);
                    }
                    commandPools[s] = pPool.get(0);

                    VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                            .sType$Default()
                            .commandPool(commandPools[s])
                            .level(VK10.VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                            .commandBufferCount(MAX_SEGMENTS_PER_SLOT);
                    int aRes = VK10.vkAllocateCommandBuffers(device, allocInfo, pCmds);
                    if (aRes != VK10.VK_SUCCESS) {
                        throw new IllegalStateException("PackRenderWorker vkAllocateCommandBuffers failed: " + aRes);
                    }
                    for (int k = 0; k < MAX_SEGMENTS_PER_SLOT; k++) {
                        primarySegments[s][k] = new VkCommandBuffer(pCmds.get(k), device);
                    }
                }
            }
            poolsInitialized = true;
        }

        @Override
        public PackFrameBracket.RecordingOutcome recordFrame(PackWorkerPacket packet, Thread workerThread) {
            ensurePools();
            executor.setWorkerOwnerThread(workerThread);
            int slot = Math.floorMod(packet.frameSlot, frameSlots);
            VkCommandBuffer[] segments = primarySegments[slot];
            PackCommandBatch.Builder batchBuilder = new PackCommandBatch.Builder(packet.frameId, slot);
            spliceCursor.beginFrame(segments, batchBuilder);

            beginPrimary(spliceCursor.active());
            PackCommandBatch.SpliceTarget workerSpliceTarget = spliceCursor;

            SnapshotPackTerrainDriver snapshotDriver = null;
            if (packet.terrainSnapshot != null) {
                if (reusableSnapshotDriver == null) {
                    reusableSnapshotDriver = new SnapshotPackTerrainDriver(
                            packet.terrainSnapshot, terrainDrawSink, terrainIndirectSink);
                } else {
                    reusableSnapshotDriver.rebind(packet.terrainSnapshot);
                }
                snapshotDriver = reusableSnapshotDriver;
            }

            long start = System.nanoTime();
            boolean recorded;
            boolean finalCompleted;
            executor.setActiveFrameSink(null);
            executor.setActiveSpliceTarget(workerSpliceTarget);
            executor.setActiveDepthSeedSnapshot(packet.depthSeedSnapshot);
            executor.setActiveFrameState(packet.frameState);
            executor.setActiveTerrainDriverOverride(snapshotDriver);
            try {
                recorded = executor.executeFrame(
                        spliceCursor.active(), packet.frameContext, packet.environment,
                        packet.frameId, slot);
                finalCompleted = executor.lastFrameFinalCompleted();
                // Same report the synchronous route files after its executeFrame:
                // without it the pack stage times are harvested here and never printed.
                executor.reportTimings(packet.frameId);
            } finally {
                executor.setActiveSpliceTarget(null);
                executor.setActiveDepthSeedSnapshot(null);
                executor.setActiveFrameState(null);
                executor.setActiveTerrainDriverOverride(null);
            }
            endPrimary(spliceCursor.active());
            batchBuilder.appendEndedSegment(spliceCursor.active());
            long end = System.nanoTime();
            return new PackFrameBracket.RecordingOutcome(
                    packet.frameId, slot, recorded, finalCompleted,
                    batchBuilder.build(), null, start, end);
        }

        private static void beginPrimary(VkCommandBuffer cmd) {
            int r = VK10.vkResetCommandBuffer(cmd, 0);
            if (r != VK10.VK_SUCCESS) {
                throw new IllegalStateException("PackRenderWorker vkResetCommandBuffer failed: " + r);
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack)
                        .sType$Default()
                        .flags(VK10.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
                int b = VK10.vkBeginCommandBuffer(cmd, beginInfo);
                if (b != VK10.VK_SUCCESS) {
                    throw new IllegalStateException("PackRenderWorker vkBeginCommandBuffer failed: " + b);
                }
            }
        }

        private static void endPrimary(VkCommandBuffer cmd) {
            int e = VK10.vkEndCommandBuffer(cmd);
            if (e != VK10.VK_SUCCESS) {
                throw new IllegalStateException("PackRenderWorker vkEndCommandBuffer failed: " + e);
            }
        }

        @Override
        public void close() {
            if (!poolsInitialized) {
                return;
            }
            VkDevice device = context.device();
            long[] poolsToDestroy = commandPools.clone();
            java.util.Arrays.fill(commandPools, 0L);
            poolsInitialized = false;
            org.soutalab.facet.vulkan.VulkanRetireQueue.retire(device.address(), () -> {
                for (long pool : poolsToDestroy) {
                    if (pool != 0L) {
                        VK10.vkDestroyCommandPool(device, pool, null);
                    }
                }
            });
        }
    }
}
