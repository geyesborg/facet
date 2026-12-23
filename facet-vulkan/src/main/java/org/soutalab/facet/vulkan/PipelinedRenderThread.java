package org.soutalab.facet.vulkan;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkExtent2D;
import org.lwjgl.vulkan.VkOffset2D;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;
import org.lwjgl.vulkan.VkViewport;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.batch.BatchPlan;

import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_LOAD;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_STORE_OP_STORE;
import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT;
import static org.lwjgl.vulkan.VK10.VK_COMMAND_BUFFER_LEVEL_PRIMARY;
import static org.lwjgl.vulkan.VK10.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
import static org.lwjgl.vulkan.VK10.VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
import static org.lwjgl.vulkan.VK10.VK_INDEX_TYPE_UINT32;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_PIPELINE_BIND_POINT_GRAPHICS;
import static org.lwjgl.vulkan.VK10.VK_SHADER_STAGE_FRAGMENT_BIT;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK10.vkAllocateCommandBuffers;
import static org.lwjgl.vulkan.VK10.vkBeginCommandBuffer;
import static org.lwjgl.vulkan.VK10.vkCmdBindDescriptorSets;
import static org.lwjgl.vulkan.VK10.vkCmdBindIndexBuffer;
import static org.lwjgl.vulkan.VK10.vkCmdBindPipeline;
import static org.lwjgl.vulkan.VK10.vkCmdBindVertexBuffers;
import static org.lwjgl.vulkan.VK10.vkCmdDrawIndexed;
import static org.lwjgl.vulkan.VK10.vkCmdDrawIndexedIndirect;
import static org.lwjgl.vulkan.VK10.vkCmdSetDepthBias;
import static org.lwjgl.vulkan.VK10.vkCmdSetLineWidth;
import static org.lwjgl.vulkan.VK10.vkCmdSetScissor;
import static org.lwjgl.vulkan.VK10.vkCmdSetViewport;
import static org.lwjgl.vulkan.VK10.vkCreateCommandPool;
import static org.lwjgl.vulkan.VK10.vkDestroyCommandPool;
import static org.lwjgl.vulkan.VK10.vkEndCommandBuffer;
import static org.lwjgl.vulkan.VK10.vkResetCommandBuffer;

/**
 * Wave 10: Dedicated pipelined Vulkan render worker thread (Phase 1 + Phase 2).
 *
 * <p>Decouples Lane 2 immediate-batch Vulkan command buffer recording from the Minecraft client
 * thread. For eligible batch segments, the MC thread captures an immutable, zero-GC snapshot of
 * the compiled {@link BatchPlan} and its resolved Vulkan handles into a pooled
 * {@link RenderBatchPacket}, claims a pre-allocated primary {@link VkCommandBuffer} from this
 * worker's per-slot pool, splices that handle into {@link FrameCoordinator}'s submission queue,
 * and enqueues the packet on a lock-free SPSC ring without waiting.
 *
 * <p>This worker thread exclusively owns and mutates its per-slot {@code VkCommandPool}s,
 * primary {@code VkCommandBuffer}s, and per-slot MDI {@link VulkanHostBuffer}s, guaranteeing
 * zero command-pool or command-buffer thread-safety violations. Before {@code vkQueueSubmit}
 * executes (on {@link AsyncPresentSubmitter}'s worker thread for async presents, or on the MC
 * thread for synchronous flushes), {@link VulkanContext} calls {@link #awaitTicket(long)} so
 * every spliced command buffer is guaranteed ended before submission — with zero MC-thread stall
 * on the steady-state async-present path.
 */
final class PipelinedRenderThread {

    static final boolean ENABLED = !DebugProps.bool("facet.vulkan.disablePipelinedRender");

    static final int MIN_OFFLOAD_ENTRIES =
            resolveMinOffloadEntries(System.getProperty("facet.vulkan.pipelinedMinEntries"));

    /**
     * The offload threshold for a raw {@code facet.vulkan.pipelinedMinEntries} value, through
     * the tree's numeric-knob grammar ({@link DebugProps#parseInt}): surrounding ASCII
     * whitespace is ignored, so a padded {@code " 16 "} is the threshold asked for instead of
     * {@code Integer.getInteger} silently resolving it to the default 8 and offloading batch
     * segments the leg meant to keep on the client thread (or the reverse below 8). Unset and
     * unrecognised values keep today's default of 8, the decode grammar (hex/octal/sign) is
     * unchanged, and the floor of 1 still applies last.
     */
    static int resolveMinOffloadEntries(String raw) {
        return Math.max(1, DebugProps.parseInt(raw, 8));
    }

    static final int FRAME_SLOTS = FrameSubmissionScheduler.FRAME_SLOTS;
    static final int MAX_SLICES_PER_SLOT = 32;
    private static final int PACKET_RING_SIZE = 64;
    private static final int PACKET_RING_MASK = PACKET_RING_SIZE - 1;
    private static final int MDI_CMD_BYTES = 20;
    private static final int MDI_INITIAL_CAPACITY = 4096;
    private static final long AWAIT_BOUND_NANOS = 10_000_000_000L; // 10s safety bound

    /** Reusable zero-GC packet describing one Lane 2 batch segment to record on the worker. */
    static final class RenderBatchPacket {
        long ticket;
        int frameSlot;
        long frameId;
        VkCommandBuffer cmd;

        // Dynamic rendering pass geometry & attachments (LOAD/STORE resume).
        long colorView;
        long depthView;
        int depthFormat;
        int renderWidth;
        int renderHeight;
        int colorLayout;
        int passAreaWidth;
        int passAreaHeight;
        boolean targetFlipped;

        // Bound buffers & instance records slice (immutable until frameSlot fence retires).
        long vertexBuffer;
        long indexBuffer;
        long recDescSet;
        int recDynOffset;
        long recordsBaseAddress;
        int recordStride;
        boolean mdiEnabled;

        // Flattened BatchPlan entries.
        int entryCount;
        int[] twinIndices = new int[64];
        int[] indexCounts = new int[64];
        int[] instanceCounts = new int[64];
        int[] firstIndices = new int[64];
        int[] vertexOffsets = new int[64];
        int[] firstInstances = new int[64];
        int[] stateKeys = new int[64];
        boolean[] textureInRecord = new boolean[64];
        long[] textureDescriptors = new long[64];

        // Dense resolved twin table for this segment (indexed by twinIndices[entry]).
        int twinCount;
        long[] twinPipeline = new long[16];
        long[] twinLayout = new long[16];
        int[] twinRecordsSet = new int[16];
        int[] twinPushBytes = new int[16];
        boolean[] twinArray = new boolean[16];
        long[] twinArraySet = new long[16];
        boolean[] twinLines = new boolean[16];

        // Dense resolved state table for this segment (indexed by stateKeys[entry]).
        int stateCount;
        boolean[] stateHasViewport = new boolean[16];
        int[] stateVpX = new int[16];
        int[] stateVpY = new int[16];
        int[] stateVpW = new int[16];
        int[] stateVpH = new int[16];
        int[] stateScX = new int[16];
        int[] stateScY = new int[16];
        int[] stateScW = new int[16];
        int[] stateScH = new int[16];
        int[] stateCullMode = new int[16];
        int[] stateFrontFace = new int[16];
        boolean[] stateDepthTest = new boolean[16];
        boolean[] stateDepthWrite = new boolean[16];
        int[] stateDepthCompareOp = new int[16];
        float[] stateBiasC = new float[16];
        float[] stateBiasS = new float[16];
        float[] stateBlendColorR = new float[16];
        float[] stateBlendColorG = new float[16];
        float[] stateBlendColorB = new float[16];
        float[] stateBlendColorA = new float[16];
        /** Each state's stencil (#1822), already resolved for the packet's pass depth format. */
        Lane2StencilState[] stateStencil = new Lane2StencilState[16];
        /** Each state's depth range (#1822), issued as its viewport's minDepth/maxDepth. */
        float[] stateDepthRangeNear = new float[16];
        float[] stateDepthRangeFar = new float[16];
        float[] stateLineWidth = new float[16];

        void captureRecordsSlice(InstanceDataStore drawRecords) {
            this.recDescSet = drawRecords.descriptorSet();
            this.recDynOffset = (int) drawRecords.descriptorDynamicOffset();
            drawRecords.noteSetBound();
            this.recordsBaseAddress = drawRecords.recordAddress(0);
            this.recordStride = InstanceDataStore.RECORD_BYTES;
        }

        void ensureEntryCapacity(int count) {
            if (this.twinIndices.length >= count) {
                return;
            }
            int cap = Math.max(count, this.twinIndices.length * 2);
            this.twinIndices = new int[cap];
            this.indexCounts = new int[cap];
            this.instanceCounts = new int[cap];
            this.firstIndices = new int[cap];
            this.vertexOffsets = new int[cap];
            this.firstInstances = new int[cap];
            this.stateKeys = new int[cap];
            this.textureInRecord = new boolean[cap];
            this.textureDescriptors = new long[cap];
        }

        void ensureTwinCapacity(int count) {
            if (this.twinPipeline.length >= count) {
                return;
            }
            int cap = Math.max(count, this.twinPipeline.length * 2);
            this.twinPipeline = java.util.Arrays.copyOf(this.twinPipeline, cap);
            this.twinLayout = java.util.Arrays.copyOf(this.twinLayout, cap);
            this.twinRecordsSet = java.util.Arrays.copyOf(this.twinRecordsSet, cap);
            this.twinPushBytes = java.util.Arrays.copyOf(this.twinPushBytes, cap);
            this.twinArray = java.util.Arrays.copyOf(this.twinArray, cap);
            this.twinArraySet = java.util.Arrays.copyOf(this.twinArraySet, cap);
            this.twinLines = java.util.Arrays.copyOf(this.twinLines, cap);
        }

        void ensureStateCapacity(int count) {
            if (this.stateHasViewport.length >= count) {
                return;
            }
            int cap = Math.max(count, this.stateHasViewport.length * 2);
            this.stateHasViewport = new boolean[cap];
            this.stateVpX = new int[cap];
            this.stateVpY = new int[cap];
            this.stateVpW = new int[cap];
            this.stateVpH = new int[cap];
            this.stateScX = new int[cap];
            this.stateScY = new int[cap];
            this.stateScW = new int[cap];
            this.stateScH = new int[cap];
            this.stateCullMode = new int[cap];
            this.stateFrontFace = new int[cap];
            this.stateDepthTest = new boolean[cap];
            this.stateDepthWrite = new boolean[cap];
            this.stateDepthCompareOp = new int[cap];
            this.stateBiasC = new float[cap];
            this.stateBiasS = new float[cap];
            this.stateBlendColorR = new float[cap];
            this.stateBlendColorG = new float[cap];
            this.stateBlendColorB = new float[cap];
            this.stateBlendColorA = new float[cap];
            this.stateStencil = new Lane2StencilState[cap];
            this.stateDepthRangeNear = new float[cap];
            this.stateDepthRangeFar = new float[cap];
            this.stateLineWidth = new float[cap];
        }
    }

    /** Functional recording hook so unit tests can exercise the ring & ticket barrier without a Vulkan device. */
    @FunctionalInterface
    interface PacketRecorder {
        void record(RenderBatchPacket packet);
    }

    private final VulkanContext context;
    private final PacketRecorder recorder;
    private final long[] slotCommandPools = new long[FRAME_SLOTS];
    private final VkCommandBuffer[][] slotCommandBuffers = new VkCommandBuffer[FRAME_SLOTS][MAX_SLICES_PER_SLOT];
    private final int[] slotSliceUsed = new int[FRAME_SLOTS];
    private final long[] slotSliceFrameIds = new long[FRAME_SLOTS];

    // Per-slot MDI buffers owned exclusively by the worker thread.
    private final VulkanHostBuffer[] slotIndirectBuffers = new VulkanHostBuffer[FRAME_SLOTS];
    private final int[] slotIndirectCursors = new int[FRAME_SLOTS];
    private final long[] slotIndirectFrameIds = new long[FRAME_SLOTS];

    private final RenderBatchPacket[] ring = new RenderBatchPacket[PACKET_RING_SIZE];
    private final AtomicLong head = new AtomicLong(0L);
    private final AtomicLong tail = new AtomicLong(0L);
    private final AtomicLong issuedTicket = new AtomicLong(0L);
    private final AtomicLong completedTicket = new AtomicLong(0L);
    private final AtomicInteger workerParked = new AtomicInteger(0);
    private final Object awaitLock = new Object();
    private volatile boolean shutdown;
    private volatile Throwable fatalError;
    private final Thread worker;

    // Telemetry counters.
    private final AtomicLong offloadedSegments = new AtomicLong();
    private final AtomicLong offloadedEntries = new AtomicLong();
    private final AtomicLong inlineFallbacks = new AtomicLong();
    private final AtomicLong workerRecordNanos = new AtomicLong();
    private final AtomicLong awaitWaitNanos = new AtomicLong();
    private final AtomicLong awaitCalls = new AtomicLong();
    private final AtomicLong workerMdiCalls = new AtomicLong();
    private final AtomicLong workerMdiDraws = new AtomicLong();
    private final AtomicLong workerSingleDraws = new AtomicLong();
    private final AtomicLong workerFailures = new AtomicLong();

    // Worker-only scratch for MDI run coalescing.
    private int runStartSlot;
    private int runCount;
    private int singleIndexCount;
    private int singleInstanceCount;
    private int singleFirstIndex;
    private int singleVertexOffset;
    private int singleFirstInstance;

    PipelinedRenderThread(VulkanContext context) {
        this.context = context;
        this.recorder = this::recordPacketVulkan;
        java.util.Arrays.fill(this.slotSliceFrameIds, -1L);
        java.util.Arrays.fill(this.slotIndirectFrameIds, -1L);
        for (int i = 0; i < PACKET_RING_SIZE; i++) {
            this.ring[i] = new RenderBatchPacket();
        }
        allocateVulkanPools(context);
        Thread t = new Thread(this::workerLoop, "Facet-Pipelined-Render");
        t.setDaemon(true);
        t.start();
        this.worker = t;
    }

    /** Package-private test constructor exercising the lock-free ring and ticket barrier without Vulkan. */
    PipelinedRenderThread(PacketRecorder testRecorder) {
        this.context = null;
        this.recorder = testRecorder;
        java.util.Arrays.fill(this.slotSliceFrameIds, -1L);
        java.util.Arrays.fill(this.slotIndirectFrameIds, -1L);
        for (int i = 0; i < PACKET_RING_SIZE; i++) {
            this.ring[i] = new RenderBatchPacket();
        }
        Thread t = new Thread(this::workerLoop, "Facet-Pipelined-Render-Test");
        t.setDaemon(true);
        t.start();
        this.worker = t;
    }

    private void allocateVulkanPools(VulkanContext ctx) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(ctx.queueFamilyIndex());
            LongBuffer pPool = stack.mallocLong(1);
            PointerBuffer pCmds = stack.mallocPointer(MAX_SLICES_PER_SLOT);
            for (int slot = 0; slot < FRAME_SLOTS; slot++) {
                int res = vkCreateCommandPool(ctx.device(), poolInfo, null, pPool);
                if (res != VK_SUCCESS) {
                    throw new IllegalStateException("PipelinedRenderThread vkCreateCommandPool failed: " + res);
                }
                long pool = pPool.get(0);
                this.slotCommandPools[slot] = pool;
                VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                        .commandPool(pool)
                        .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                        .commandBufferCount(MAX_SLICES_PER_SLOT);
                res = vkAllocateCommandBuffers(ctx.device(), allocInfo, pCmds);
                if (res != VK_SUCCESS) {
                    throw new IllegalStateException("PipelinedRenderThread vkAllocateCommandBuffers failed: " + res);
                }
                for (int s = 0; s < MAX_SLICES_PER_SLOT; s++) {
                    this.slotCommandBuffers[slot][s] = new VkCommandBuffer(pCmds.get(s), ctx.device());
                }
            }
        }
    }

    boolean isUsable() {
        return !this.shutdown && this.fatalError == null;
    }

    /**
     * Checks whether both the packet ring and the per-slot command buffer slice table have
     * capacity for one more offloaded segment on {@code (frameSlot, frameId)}.
     * Called on the producer (MC) thread.
     */
    boolean canAccept(int frameSlot, long frameId) {
        if (!isUsable() || frameSlot < 0 || frameSlot >= FRAME_SLOTS) {
            return false;
        }
        long h = this.head.get();
        long t = this.tail.get();
        if (h - t >= PACKET_RING_SIZE) {
            return false;
        }
        int used = this.slotSliceFrameIds[frameSlot] == frameId ? this.slotSliceUsed[frameSlot] : 0;
        return used < MAX_SLICES_PER_SLOT;
    }

    /**
     * Returns the next free packet slot for the producer (MC) thread to populate before calling
     * {@link #commitPacket(int, long)}. Caller MUST have verified {@link #canAccept(int, long)}.
     */
    RenderBatchPacket preparePacket(int frameSlot, long frameId) {
        if (this.slotSliceFrameIds[frameSlot] != frameId) {
            this.slotSliceFrameIds[frameSlot] = frameId;
            this.slotSliceUsed[frameSlot] = 0;
        }
        int slice = this.slotSliceUsed[frameSlot];
        RenderBatchPacket packet = this.ring[(int) (this.head.get() & PACKET_RING_MASK)];
        packet.frameSlot = frameSlot;
        packet.frameId = frameId;
        packet.cmd = this.context != null ? this.slotCommandBuffers[frameSlot][slice] : null;
        return packet;
    }

    /**
     * Publishes the populated packet to the worker thread and advances the slice cursor.
     *
     * @return the monotonic ticket that {@link #awaitTicket(long)} must observe before
     *         {@code vkQueueSubmit} submits {@code packet.cmd}.
     */
    long commitPacket(RenderBatchPacket packet) {
        long ticket = this.issuedTicket.incrementAndGet();
        packet.ticket = ticket;
        this.slotSliceUsed[packet.frameSlot]++;
        this.offloadedSegments.incrementAndGet();
        this.offloadedEntries.addAndGet(packet.entryCount);
        this.head.lazySet(this.head.get() + 1L);
        if (this.workerParked.get() != 0 && this.workerParked.compareAndSet(1, 0)) {
            LockSupport.unpark(this.worker);
        }
        return ticket;
    }

    void noteInlineFallback() {
        this.inlineFallbacks.incrementAndGet();
    }

    /**
     * Waits until the worker has finished recording and ending every command buffer up through
     * {@code ticket}. Called on {@link AsyncPresentSubmitter}'s worker thread right before
     * {@code vkQueueSubmit} (zero MC-thread stall!) or on the MC thread before synchronous flushes.
     */
    void awaitTicket(long ticket) {
        if (ticket <= 0L) {
            return;
        }
        if (this.completedTicket.get() >= ticket) {
            return;
        }
        this.awaitCalls.incrementAndGet();
        long start = System.nanoTime();
        // Short spin before blocking so micro-segments complete with sub-microsecond latency.
        for (int spin = 0; spin < 256; spin++) {
            if (this.completedTicket.get() >= ticket || this.shutdown || this.fatalError != null) {
                this.awaitWaitNanos.addAndGet(System.nanoTime() - start);
                return;
            }
            Thread.onSpinWait();
        }
        long deadline = start + AWAIT_BOUND_NANOS;
        synchronized (this.awaitLock) {
            while (this.completedTicket.get() < ticket && !this.shutdown && this.fatalError == null) {
                long remainingNanos = deadline - System.nanoTime();
                if (remainingNanos <= 0L) {
                    System.err.println("[Facet] FACET_PIPELINED_RENDER_TIMEOUT ticket=" + ticket
                            + " completed=" + this.completedTicket.get());
                    break;
                }
                long waitMs = Math.max(1L, Math.min(50L, remainingNanos / 1_000_000L));
                try {
                    this.awaitLock.wait(waitMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        this.awaitWaitNanos.addAndGet(System.nanoTime() - start);
    }

    /** Waits for all currently issued packets to finish recording. */
    void drain() {
        awaitTicket(this.issuedTicket.get());
    }

    private void workerLoop() {
        int emptySpins = 0;
        while (!this.shutdown) {
            long t = this.tail.get();
            long h = this.head.get();
            if (t == h) {
                if (emptySpins < 512) {
                    emptySpins++;
                    Thread.onSpinWait();
                } else {
                    this.workerParked.set(1);
                    if (this.tail.get() == this.head.get() && !this.shutdown) {
                        LockSupport.parkNanos(1_000_000L);
                    }
                    this.workerParked.set(0);
                }
                continue;
            }
            emptySpins = 0;
            RenderBatchPacket packet = this.ring[(int) (t & PACKET_RING_MASK)];
            long start = System.nanoTime();
            try {
                this.recorder.record(packet);
            } catch (Throwable error) {
                this.fatalError = error;
                this.workerFailures.incrementAndGet();
                System.err.println("[Facet] FACET_PIPELINED_RENDER_ERROR ticket=" + packet.ticket + " err=" + error);
                error.printStackTrace(System.err);
            } finally {
                this.workerRecordNanos.addAndGet(System.nanoTime() - start);
                long doneTicket = packet.ticket;
                packet.cmd = null;
                this.tail.lazySet(t + 1L);
                this.completedTicket.lazySet(doneTicket);
                synchronized (this.awaitLock) {
                    this.awaitLock.notifyAll();
                }
            }
        }
    }

    private VulkanHostBuffer ensureIndirectBuffer(int slot, long frameId) {
        if (this.context == null || slot < 0 || slot >= FRAME_SLOTS) {
            return null;
        }
        VulkanHostBuffer buf = this.slotIndirectBuffers[slot];
        if (buf == null) {
            try {
                buf = new VulkanHostBuffer(this.context,
                        (long) MDI_INITIAL_CAPACITY * MDI_CMD_BYTES,
                        VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT);
                this.slotIndirectBuffers[slot] = buf;
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        if (this.slotIndirectFrameIds[slot] != frameId) {
            this.slotIndirectFrameIds[slot] = frameId;
            this.slotIndirectCursors[slot] = 0;
        }
        return buf;
    }

    private void flushIndirectRun(VkCommandBuffer cmd, long indirectBufHandle) {
        int count = this.runCount;
        if (count == 0) {
            return;
        }
        this.runCount = 0;
        if (count == 1) {
            vkCmdDrawIndexed(cmd, this.singleIndexCount, this.singleInstanceCount,
                    this.singleFirstIndex, this.singleVertexOffset, this.singleFirstInstance);
            this.workerSingleDraws.incrementAndGet();
        } else {
            vkCmdDrawIndexedIndirect(cmd, indirectBufHandle,
                    (long) this.runStartSlot * MDI_CMD_BYTES, count, MDI_CMD_BYTES);
            this.workerMdiCalls.incrementAndGet();
            this.workerMdiDraws.addAndGet(count);
        }
    }

    private void recordPacketVulkan(RenderBatchPacket p) {
        VkCommandBuffer cmd = p.cmd;
        if (cmd == null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int res = vkResetCommandBuffer(cmd, 0);
            if (res != VK_SUCCESS) {
                throw new IllegalStateException("PipelinedRenderThread vkResetCommandBuffer failed: " + res);
            }
            VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack).sType$Default()
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
            res = vkBeginCommandBuffer(cmd, beginInfo);
            if (res != VK_SUCCESS) {
                throw new IllegalStateException("PipelinedRenderThread vkBeginCommandBuffer failed: " + res);
            }

            // Issue #3973: the borrow acquire this begin needs is recorded by the render thread at the
            // hand-off, into the buffer submitted ahead of this one. It cannot be decided here: by now
            // the render thread may have folded the present transition into a buffer submitted after this
            // one, and the tracked layout describes that later point.

            // Resume dynamic rendering with LOAD/STORE on the exact target views & layouts.
            VkRenderingAttachmentInfo.Buffer colorInfo = VkRenderingAttachmentInfo.calloc(1, stack);
            colorInfo.get(0).sType$Default()
                    .imageView(p.colorView)
                    .imageLayout(p.colorLayout)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            VkRenderingAttachmentInfo depthInfo = VkRenderingAttachmentInfo.calloc(stack).sType$Default()
                    .imageView(p.depthView)
                    .imageLayout(VulkanTerrainPipeline.DEPTH_ATTACHMENT_LAYOUT)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            VkRenderingInfo rendering = VkRenderingInfo.calloc(stack).sType$Default()
                    .renderArea(VkRect2D.calloc(stack)
                            .offset(VkOffset2D.calloc(stack).set(0, 0))
                            .extent(VkExtent2D.calloc(stack).set(p.renderWidth, p.renderHeight)))
                    .layerCount(1)
                    .pColorAttachments(colorInfo)
                    .pDepthAttachment(depthInfo);
            if (VulkanDepthFormat.hasStencil(p.depthFormat)) {
                rendering.pStencilAttachment(depthInfo);
            }
            VK13.vkCmdBeginRendering(cmd, rendering);

            // Baseline pass viewport & scissor so entries without custom viewports are always valid.
            int baseW = Math.max(1, p.passAreaWidth);
            int baseH = Math.max(1, p.passAreaHeight);
            int baseVpY = p.targetFlipped ? baseH : 0;
            int baseVpH = p.targetFlipped ? -baseH : baseH;
            VkViewport.Buffer vpBuf = VkViewport.calloc(1, stack);
            vpBuf.get(0).x(0.0F).y((float) baseVpY).width((float) baseW)
                    .height((float) baseVpH).minDepth(0.0F).maxDepth(1.0F);
            vkCmdSetViewport(cmd, 0, vpBuf);
            VkRect2D.Buffer scBuf = VkRect2D.calloc(1, stack);
            scBuf.get(0).offset().set(0, 0);
            scBuf.get(0).extent().set(baseW, baseH);
            vkCmdSetScissor(cmd, 0, scBuf);

            vkCmdBindVertexBuffers(cmd, 0, stack.longs(p.vertexBuffer), stack.longs(0L));
            vkCmdBindIndexBuffer(cmd, p.indexBuffer, 0L, VK_INDEX_TYPE_UINT32);

            LongBuffer singleSetBuf = stack.mallocLong(1);
            IntBuffer singleOffsetBuf = stack.mallocInt(1);

            VulkanHostBuffer indirectBuf = p.mdiEnabled ? ensureIndirectBuffer(p.frameSlot, p.frameId) : null;
            long indirectBufHandle = indirectBuf != null ? indirectBuf.buffer() : 0L;
            long indirectBaseAddr = indirectBuf != null ? indirectBuf.mappedAddress() : 0L;
            int indirectCap = indirectBuf != null ? (int) (indirectBuf.size() / MDI_CMD_BYTES) : 0;
            int indirectCursor = indirectBuf != null ? this.slotIndirectCursors[p.frameSlot] : 0;

            this.runCount = 0;
            this.runStartSlot = 0;

            int boundTwinIdx = -1;
            int boundStateKey = -1;
            long boundTexDesc = 0L;
            boolean texBound = false;
            boolean arraySetBound = false;
            long boundRecordsLayout = 0L;
            int boundRecordsSetIndex = -1;
            long boundRecordsDescSet = 0L;
            int boundRecordsOffset = Integer.MIN_VALUE;
            long boundArrayLayout = 0L;
            long boundArraySet = 0L;
            long boundTexLayout = 0L;
            int lastPushedInstance = -1;
            long lastPushedLayout = 0L;

            // Dynamic state dedup trackers (fresh per primary CB).
            int curVpX = 0, curVpY = baseVpY, curVpW = baseW, curVpH = baseVpH;
            // The baseline viewport above is GL's initial [0,1] depth range (#1822).
            float curVpMinDepth = 0.0F, curVpMaxDepth = 1.0F;
            int curScX = 0, curScY = 0, curScW = baseW, curScH = baseH;
            int curCull = -1, curFront = -1, curDepthTest = -1, curDepthWrite = -1, curCompare = -1;
            float curBiasC = Float.NaN, curBiasS = Float.NaN, curLineWidth = Float.NaN;
            float curBlendR = Float.NaN, curBlendG = Float.NaN;
            float curBlendB = Float.NaN, curBlendA = Float.NaN;
            Lane2StencilState curStencil = null;

            int entries = p.entryCount;
            for (int i = 0; i < entries; i++) {
                int twinIdx = p.twinIndices[i];
                if (twinIdx != boundTwinIdx) {
                    flushIndirectRun(cmd, indirectBufHandle);
                    boundTwinIdx = twinIdx;
                    long pipeline = p.twinPipeline[twinIdx];
                    long layout = p.twinLayout[twinIdx];
                    int recordsSet = p.twinRecordsSet[twinIdx];
                    boolean isArray = p.twinArray[twinIdx];
                    long arraySet = p.twinArraySet[twinIdx];
                    boolean isLines = p.twinLines[twinIdx];

                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
                    if (layout != boundRecordsLayout
                            || recordsSet != boundRecordsSetIndex
                            || p.recDescSet != boundRecordsDescSet
                            || p.recDynOffset != boundRecordsOffset) {
                        singleSetBuf.put(0, p.recDescSet);
                        singleOffsetBuf.put(0, p.recDynOffset);
                        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout,
                                recordsSet, singleSetBuf, singleOffsetBuf);
                        boundRecordsLayout = layout;
                        boundRecordsSetIndex = recordsSet;
                        boundRecordsDescSet = p.recDescSet;
                        boundRecordsOffset = p.recDynOffset;
                        if (recordsSet == 0) {
                            arraySetBound = false;
                            boundArrayLayout = 0L;
                            boundArraySet = 0L;
                            boundTexLayout = 0L;
                        }
                    }
                    if (isArray) {
                        if (!arraySetBound || layout != boundArrayLayout || arraySet != boundArraySet) {
                            singleSetBuf.put(0, arraySet);
                            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout,
                                    0, singleSetBuf, null);
                            boundArrayLayout = layout;
                            boundArraySet = arraySet;
                            boundTexLayout = 0L;
                            arraySetBound = true;
                        }
                    } else if (recordsSet != 0 && texBound && boundTexDesc != 0L
                            && !arraySetBound && boundTexLayout != layout) {
                        singleSetBuf.put(0, boundTexDesc);
                        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout,
                                0, singleSetBuf, null);
                        boundTexLayout = layout;
                    }
                    if (isLines && boundStateKey >= 0) {
                        float lw = p.stateLineWidth[boundStateKey];
                        vkCmdSetLineWidth(cmd, lw);
                        curLineWidth = lw;
                    }
                }

                long layout = p.twinLayout[boundTwinIdx];
                int recordsSet = p.twinRecordsSet[boundTwinIdx];
                boolean isArray = p.twinArray[boundTwinIdx];
                boolean isLines = p.twinLines[boundTwinIdx];
                int pushBytes = p.twinPushBytes[boundTwinIdx];

                if (p.textureInRecord[i]) {
                    texBound = false;
                } else {
                    long desc = p.textureDescriptors[i];
                    if (isArray) {
                        long arraySet = p.twinArraySet[boundTwinIdx];
                        if (!arraySetBound || layout != boundArrayLayout || arraySet != boundArraySet) {
                            flushIndirectRun(cmd, indirectBufHandle);
                            singleSetBuf.put(0, arraySet);
                            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout,
                                    0, singleSetBuf, null);
                            boundArrayLayout = layout;
                            boundArraySet = arraySet;
                            boundTexLayout = 0L;
                            arraySetBound = true;
                        }
                    } else if (recordsSet != 0) {
                        if (desc == 0L) {
                            // Dropped texture (already counted on MC thread during packet capture).
                            texBound = false;
                            boundTexDesc = 0L;
                            continue;
                        }
                        if (!texBound || desc != boundTexDesc || boundTexLayout != layout || arraySetBound) {
                            flushIndirectRun(cmd, indirectBufHandle);
                            arraySetBound = false;
                            boundArrayLayout = 0L;
                            boundArraySet = 0L;
                            singleSetBuf.put(0, desc);
                            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout,
                                    0, singleSetBuf, null);
                            boundTexLayout = layout;
                            boundTexDesc = desc;
                            texBound = true;
                        }
                    }
                }

                int sk = p.stateKeys[i];
                if (sk != boundStateKey) {
                    flushIndirectRun(cmd, indirectBufHandle);
                    boundStateKey = sk;
                    // #1822: the depth range rides the viewport command, as on the recorder's
                    // inline path (facet$issueViewportScissor); a state without a viewport
                    // inherits the last viewport command whole, rectangle and range alike.
                    if (p.stateHasViewport[sk]) {
                        int vx = p.stateVpX[sk], vy = p.stateVpY[sk], vw = p.stateVpW[sk], vh = p.stateVpH[sk];
                        float dn = p.stateDepthRangeNear[sk], df = p.stateDepthRangeFar[sk];
                        if (vx != curVpX || vy != curVpY || vw != curVpW || vh != curVpH
                                || dn != curVpMinDepth || df != curVpMaxDepth) {
                            vpBuf.get(0).x(vx).y(vy).width(vw).height(vh).minDepth(dn).maxDepth(df);
                            vkCmdSetViewport(cmd, 0, vpBuf);
                            curVpX = vx; curVpY = vy; curVpW = vw; curVpH = vh;
                            curVpMinDepth = dn; curVpMaxDepth = df;
                        }
                        int sx = p.stateScX[sk], sy = p.stateScY[sk], sw = p.stateScW[sk], sh = p.stateScH[sk];
                        if (sx != curScX || sy != curScY || sw != curScW || sh != curScH) {
                            scBuf.get(0).offset().set(sx, sy);
                            scBuf.get(0).extent().set(sw, sh);
                            vkCmdSetScissor(cmd, 0, scBuf);
                            curScX = sx; curScY = sy; curScW = sw; curScH = sh;
                        }
                    }
                    int cull = p.stateCullMode[sk];
                    if (cull != curCull) {
                        VK13.vkCmdSetCullMode(cmd, cull);
                        curCull = cull;
                    }
                    int front = p.stateFrontFace[sk];
                    if (front != curFront) {
                        VK13.vkCmdSetFrontFace(cmd, front);
                        curFront = front;
                    }
                    int dt = p.stateDepthTest[sk] ? 1 : 0;
                    if (dt != curDepthTest) {
                        VK13.vkCmdSetDepthTestEnable(cmd, p.stateDepthTest[sk]);
                        curDepthTest = dt;
                    }
                    int dw = p.stateDepthWrite[sk] ? 1 : 0;
                    if (dw != curDepthWrite) {
                        VK13.vkCmdSetDepthWriteEnable(cmd, p.stateDepthWrite[sk]);
                        curDepthWrite = dw;
                    }
                    int cmp = p.stateDepthCompareOp[sk];
                    if (cmp != curCompare) {
                        VK13.vkCmdSetDepthCompareOp(cmd, cmp);
                        curCompare = cmp;
                    }
                    float bc = p.stateBiasC[sk];
                    float bs = p.stateBiasS[sk];
                    if (bc != curBiasC || bs != curBiasS) {
                        vkCmdSetDepthBias(cmd, bc, 0.0F, bs);
                        curBiasC = bc;
                        curBiasS = bs;
                    }
                    // #1822: the state's blend constants, on the bias's terms - every
                    // immediate pipeline declares them dynamic, so the first state of
                    // the buffer issues (NaN trackers) and a colour change re-issues.
                    float br = p.stateBlendColorR[sk];
                    float bg = p.stateBlendColorG[sk];
                    float bb = p.stateBlendColorB[sk];
                    float ba = p.stateBlendColorA[sk];
                    if (br != curBlendR || bg != curBlendG || bb != curBlendB || ba != curBlendA) {
                        try (org.lwjgl.system.MemoryStack blendStack =
                                org.lwjgl.system.MemoryStack.stackPush()) {
                            org.lwjgl.vulkan.VK10.vkCmdSetBlendConstants(cmd,
                                    blendStack.floats(br, bg, bb, ba));
                        }
                        curBlendR = br;
                        curBlendG = bg;
                        curBlendB = bb;
                        curBlendA = ba;
                    }
                    // #1822: the state's stencil, on the blend constants' terms - resolved for this
                    // packet's pass at capture, issued here deduped (null tracker = first state).
                    curStencil = Lane2StencilState.issue(cmd, p.stateStencil[sk], curStencil);
                    if (isLines) {
                        float lw = p.stateLineWidth[sk];
                        if (lw != curLineWidth) {
                            vkCmdSetLineWidth(cmd, lw);
                            curLineWidth = lw;
                        }
                    }
                }

                int indexCount = p.indexCounts[i];
                int instanceCount = p.instanceCounts[i];
                int firstIndex = p.firstIndices[i];
                int vertexOffset = p.vertexOffsets[i];
                int firstInstance = p.firstInstances[i];

                if (pushBytes == 0 && indirectBufHandle != 0L) {
                    if (indirectCursor < indirectCap) {
                        long dst = indirectBaseAddr + (long) indirectCursor * MDI_CMD_BYTES;
                        MemoryUtil.memPutInt(dst, indexCount);
                        MemoryUtil.memPutInt(dst + 4L, instanceCount);
                        MemoryUtil.memPutInt(dst + 8L, firstIndex);
                        MemoryUtil.memPutInt(dst + 12L, vertexOffset);
                        MemoryUtil.memPutInt(dst + 16L, firstInstance);
                        if (this.runCount == 0) {
                            this.runStartSlot = indirectCursor;
                            this.singleIndexCount = indexCount;
                            this.singleInstanceCount = instanceCount;
                            this.singleFirstIndex = firstIndex;
                            this.singleVertexOffset = vertexOffset;
                            this.singleFirstInstance = firstInstance;
                        }
                        indirectCursor++;
                        this.runCount++;
                        continue;
                    }
                    flushIndirectRun(cmd, indirectBufHandle);
                } else if (this.runCount > 0) {
                    flushIndirectRun(cmd, indirectBufHandle);
                }

                if (pushBytes > 0 && (firstInstance != lastPushedInstance || layout != lastPushedLayout)) {
                    long addr = p.recordsBaseAddress + (long) firstInstance * p.recordStride;
                    VK10.nvkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, pushBytes, addr);
                    lastPushedInstance = firstInstance;
                    lastPushedLayout = layout;
                }
                vkCmdDrawIndexed(cmd, indexCount, instanceCount, firstIndex, vertexOffset, firstInstance);
                this.workerSingleDraws.incrementAndGet();
            }

            flushIndirectRun(cmd, indirectBufHandle);
            if (indirectBuf != null) {
                this.slotIndirectCursors[p.frameSlot] = indirectCursor;
            }

            VK13.vkCmdEndRendering(cmd);
            res = vkEndCommandBuffer(cmd);
            if (res != VK_SUCCESS) {
                throw new IllegalStateException("PipelinedRenderThread vkEndCommandBuffer failed: " + res);
            }
        }
    }

    String summary() {
        return "[offloaded=" + this.offloadedSegments.get()
                + " entries=" + this.offloadedEntries.get()
                + " inline=" + this.inlineFallbacks.get()
                + " recordMs=" + (this.workerRecordNanos.get() / 1_000_000L)
                + " awaitMs=" + (this.awaitWaitNanos.get() / 1_000_000L)
                + " awaits=" + this.awaitCalls.get()
                + " mdiCalls=" + this.workerMdiCalls.get()
                + " mdiDraws=" + this.workerMdiDraws.get()
                + " single=" + this.workerSingleDraws.get()
                + " fail=" + this.workerFailures.get() + "]";
    }

    long offloadedSegmentsCount() {
        return this.offloadedSegments.get();
    }

    long completedTicketValue() {
        return this.completedTicket.get();
    }

    void close() {
        drain();
        this.shutdown = true;
        LockSupport.unpark(this.worker);
        try {
            this.worker.join(2000L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        for (int slot = 0; slot < FRAME_SLOTS; slot++) {
            VulkanHostBuffer buf = this.slotIndirectBuffers[slot];
            if (buf != null) {
                try {
                    buf.delete();
                } catch (RuntimeException ignored) {
                }
                this.slotIndirectBuffers[slot] = null;
            }
            long pool = this.slotCommandPools[slot];
            if (pool != VK_NULL_HANDLE && this.context != null && this.context.device() != null) {
                vkDestroyCommandPool(this.context.device(), pool, null);
                this.slotCommandPools[slot] = VK_NULL_HANDLE;
            }
            java.util.Arrays.fill(this.slotCommandBuffers[slot], null);
        }
    }
}
