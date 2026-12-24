package org.soutalab.facet.vulkan;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.bindless.BindlessTextureBinding;

/**
 * Wave 8C: Lock-free SPSC asynchronous command-stream worker for Lane 2 immediate groups.
 *
 * <p>As soon as the Minecraft client thread closes and queues an {@link ImmediateGroup}, this
 * worker concurrently computes world-space translucent centroid distance keys and pre-warms
 * bindless array pipeline twins off the render thread while the client thread continues building
 * subsequent draws. Before a window drains or retires any mesh (and before device teardown),
 * {@link #drain()} waits for all in-flight packets to finish so no vertex memory is ever read
 * after release and no Vulkan command-buffer thread-safety rule is ever violated.
 */
final class Lane2AsyncStream {
    static final boolean ENABLED = !DebugProps.bool("facet.vulkan.disableAsyncLane2");
    static final int UNCOMPUTED_DISTANCE = Integer.MIN_VALUE;

    private static final int RING_CAPACITY = 1024;
    private static final int RING_MASK = RING_CAPACITY - 1;
    static final long DRAIN_BACKSTOP_NANOS = 10_000_000L;

    private final ImmediateGroup[] ringGroups = new ImmediateGroup[RING_CAPACITY];
    private final Object[] ringArrayPipelines = new Object[RING_CAPACITY];
    private final long[] ringArrayLayouts = new long[RING_CAPACITY];

    private final AtomicLong head = new AtomicLong(0L);
    private final AtomicLong tail = new AtomicLong(0L);
    private final AtomicInteger waiter = new AtomicInteger(0);
    /** The thread parked in {@link #drain()}, or null; the worker unparks it at {@link #drainTarget}. */
    private volatile Thread drainWaiter;
    /** The tail position {@link #drainWaiter} waits for; written before the waiter is published. */
    private volatile long drainTarget;
    private volatile boolean shutdown;
    private volatile ImmediateRecordsPipelines recordsPipelines;

    private final Thread worker;

    // Telemetry counters (written by producer or worker, read at verification summary).
    long enqueuedDistance;
    long enqueuedArrayPrewarm;
    long distanceHits;
    long distanceFallbacks;
    /** Times a drain parked; one per drain that outlasts its spins, unless a wake was spurious. */
    long drainParks;

    Lane2AsyncStream(ImmediateRecordsPipelines recordsPipelines) {
        this.recordsPipelines = recordsPipelines;
        Thread t = new Thread(this::workerLoop, "Facet-Lane2-Async");
        t.setDaemon(true);
        t.start();
        this.worker = t;
    }

    /**
     * Enqueues a closed immediate group for asynchronous translucent distance-key computation
     * and/or bindless array pipeline pre-warming. Non-blocking: if the ring is full, silently
     * skips and the synchronous path computes on demand.
     */
    void offer(ImmediateGroup group, VulkanContext context) {
        if (this.shutdown || group == null) {
            return;
        }
        boolean wantDistance = needsAsyncDistance(group);
        if (wantDistance && group.mesh.facet$positionSums() != null) {
            // The append already added the positions up, so the key is a few multiplications: no hand-off needed.
            group.asyncDistanceKey = Lane2ImmediateRecorder.facet$batchDistanceKey(group, group.mesh, null);
            wantDistance = false;
        }
        Object arrayCandidate = null;
        long arrayLayout = 0L;
        if (group.prepared != null && group.prepared.pipeline != null && context != null) {
            BindlessTextureBinding binding = context.bindlessBinding();
            if (binding != null && binding.descriptorSetLayout() != 0L) {
                Object pipe = group.prepared.pipeline;
                if ((pipe instanceof VulkanImmediateTextureRecordsPipeline p && p.facet$bindlessArrayEligible())
                        || (pipe instanceof VulkanImmediateItemRecordsPipeline p2 && p2.facet$bindlessArrayEligible())
                        || (pipe instanceof VulkanImmediateBlockRecordsPipeline p3 && p3.facet$bindlessArrayEligible())
                        || (pipe instanceof VulkanImmediateParticleRecordsPipeline p4 && p4.facet$bindlessArrayEligible())) {
                    ImmediateRecordsPipelines rp = this.recordsPipelines;
                    if (rp != null && !rp.facet$hasArrayTwinCached(pipe)) {
                        arrayCandidate = pipe;
                        arrayLayout = binding.descriptorSetLayout();
                    }
                }
            }
        }
        if (!wantDistance && arrayCandidate == null) {
            return;
        }
        long h = this.head.get();
        long t = this.tail.get();
        if (h - t >= RING_CAPACITY) {
            return; // Ring full; synchronous path handles cleanly without stalling MC thread.
        }
        int slot = (int) (h & RING_MASK);
        this.ringGroups[slot] = wantDistance ? group : null;
        this.ringArrayPipelines[slot] = arrayCandidate;
        this.ringArrayLayouts[slot] = arrayLayout;
        // A full volatile store, not lazySet: the read of the waiter flag below must not pass it, or the
        // worker parks on an empty ring while this side still reads it as awake and skips the unpark.
        this.head.set(h + 1L);
        if (wantDistance) {
            this.enqueuedDistance++;
        }
        if (arrayCandidate != null) {
            this.enqueuedArrayPrewarm++;
        }
        if (this.waiter.get() != 0) {
            LockSupport.unpark(this.worker);
        }
    }

    /**
     * Waits until all previously offered packets have been processed by the worker thread.
     * Must be called before retiring/freeing meshes or tearing down Vulkan pipelines.
     *
     * <p>The worker unparks this thread when it reaches the target. The park's timeout is only a backstop:
     * polling with a short timeout instead overslept, because Windows rounds a 50 us park up to its timer
     * period, 0.5 to 2 ms here, long after the worker had finished.
     */
    void drain() {
        long target = this.head.get();
        if (this.tail.get() >= target) {
            return;
        }
        if (this.waiter.get() != 0) {
            LockSupport.unpark(this.worker);
        }
        for (int spin = 0; spin < 64; spin++) {
            Thread.onSpinWait();
            if (this.tail.get() >= target) {
                return;
            }
        }
        this.drainTarget = target;
        this.drainWaiter = Thread.currentThread();
        try {
            while (this.tail.get() < target && !this.shutdown) {
                this.drainParks++;
                LockSupport.parkNanos(DRAIN_BACKSTOP_NANOS);
            }
        } finally {
            this.drainWaiter = null;
        }
    }

    void close() {
        this.shutdown = true;
        LockSupport.unpark(this.worker);
        try {
            this.worker.join(500L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    String summary() {
        return "[distEnq=" + this.enqueuedDistance
                + " distHit=" + this.distanceHits
                + " distFallback=" + this.distanceFallbacks
                + " arrayPrewarm=" + this.enqueuedArrayPrewarm + "]";
    }

    private static boolean needsAsyncDistance(ImmediateGroup group) {
        if (group.closedInUiBracket || group.fromFontRun) {
            return false;
        }
        VulkanDynamicMesh mesh = group.mesh;
        if (mesh == null || !mesh.usesSharedQuadIndex() || mesh.vertexCount() <= 0
                || (mesh.vertexCount() & 3) != 0 || mesh.vertexAddress() == 0L
                || mesh.layout() == null || mesh.layout().stride <= 0) {
            return false;
        }
        if (group.modelView == null || group.modelView.length < 16) {
            return false;
        }
        return !Lane2ImmediateRecorder.facet$batchOrderFree(group);
    }

    private void workerLoop() {
        while (!this.shutdown) {
            long t = this.tail.get();
            long h = this.head.get();
            if (t == h) {
                this.waiter.set(1);
                if (this.tail.get() == this.head.get() && !this.shutdown) {
                    LockSupport.parkNanos(2_000_000L);
                }
                this.waiter.set(0);
                continue;
            }
            while (t < h && !this.shutdown) {
                int slot = (int) (t & RING_MASK);
                ImmediateGroup group = this.ringGroups[slot];
                Object arrayPipe = this.ringArrayPipelines[slot];
                long arrayLayout = this.ringArrayLayouts[slot];
                this.ringGroups[slot] = null;
                this.ringArrayPipelines[slot] = null;
                this.ringArrayLayouts[slot] = 0L;
                try {
                    if (group != null && group.asyncDistanceKey == UNCOMPUTED_DISTANCE) {
                        VulkanDynamicMesh mesh = group.mesh;
                        if (mesh != null && mesh.vertexAddress() != 0L && mesh.vertexCount() > 0
                                && mesh.layout() != null && mesh.layout().stride > 0) {
                            int stride = mesh.layout().stride;
                            ByteBuffer vertices = MemoryUtil.memByteBuffer(
                                    mesh.vertexAddress(), mesh.vertexCount() * stride);
                            group.asyncDistanceKey = Lane2ImmediateRecorder.facet$batchDistanceKey(
                                    group.modelView, vertices, mesh.vertexCount(), stride, mesh.layout().position);
                        }
                    }
                    if (arrayPipe != null && arrayLayout != 0L) {
                        ImmediateRecordsPipelines rp = this.recordsPipelines;
                        if (rp != null) {
                            rp.facet$prewarmArrayTwin(arrayPipe, arrayLayout);
                        }
                    }
                } catch (Throwable ignored) {
                    // Fail-safe: synchronous draw path will compute distance / pipeline if worker failed.
                }
                t++;
                // A full volatile store, so the waiter read below cannot pass it: either this side sees the
                // drainer, or the drainer's re-check after publishing itself sees this tail.
                this.tail.set(t);
                Thread drainer = this.drainWaiter;
                if (drainer != null && t >= this.drainTarget) {
                    LockSupport.unpark(drainer);
                }
            }
        }
    }
}
