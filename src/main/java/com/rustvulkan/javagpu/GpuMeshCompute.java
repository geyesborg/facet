/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.rustvulkan.wgpu.WGPUBindGroupDescriptor;
import com.rustvulkan.wgpu.WGPUBindGroupEntry;
import com.rustvulkan.wgpu.WGPUBindGroupLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUBindGroupLayoutEntry;
import com.rustvulkan.wgpu.WGPUBufferBindingLayout;
import com.rustvulkan.wgpu.WGPUBufferDescriptor;
import com.rustvulkan.wgpu.WGPUBufferMapCallback;
import com.rustvulkan.wgpu.WGPUBufferMapCallbackInfo;
import com.rustvulkan.wgpu.WGPUChainedStruct;
import com.rustvulkan.wgpu.WGPUComputePassDescriptor;
import com.rustvulkan.wgpu.WGPUComputePipelineDescriptor;
import com.rustvulkan.wgpu.WGPUPassTimestampWrites;
import com.rustvulkan.wgpu.WGPUQuerySetDescriptor;
import com.rustvulkan.wgpu.WGPUComputeState;
import com.rustvulkan.wgpu.WGPUPipelineLayoutDescriptor;
import com.rustvulkan.wgpu.WGPUShaderModuleDescriptor;
import com.rustvulkan.wgpu.WGPUShaderSourceWGSL;
import com.rustvulkan.wgpu.WebGPU;

/**
 * Java-owned compute dispatcher for the byte-exact mesh shader. This first
 * integration slice is deliberately synchronous and single-section: it trades
 * throughput for a simple correctness boundary whose readback can be compared
 * byte-for-byte with JavaMesher's BufferBuilder output. Batching/pipelining is
 * a later optimization after production equality is proven.
 */
public final class GpuMeshCompute implements AutoCloseable {
    /** Batch-wide per-cell vertex pool (vertices); matches POOL_VERTS in the shader. */
    private static final long POOL_VERTS = 2097152L;
    /** Per slot: 16384 counts then 16384 pool offsets (cell * 4 + layer). */
    private static final long COUNT_WORDS_PER_SLOT = 32768L;
    private static final int DENSE_CAP = 32768;
    private static final int DENSE_HEADER = 16;
    private static final int DENSE_WORDS = DENSE_HEADER + 4 * DENSE_CAP * 7;
    private static final int SORT_CAP = 1024;
    private static final int SORTED_WORDS = 4 + SORT_CAP * 28;
    private static final int JOB_WORDS = 8;
    private static final int MAX_BATCH = 8;
    /** WGSL struct sizes: GpuFacts (6 x vec4), GpuModel (16 x vec4), GpuQuad (28 words + 3 x vec4). */
    private static final long FACT_RECORD_BYTES = 96L;
    private static final long MODEL_RECORD_BYTES = 256L;
    private static final long QUAD_RECORD_BYTES = 160L;
    private static final long BATCH_COLLECT_NS = 500_000L;
    private static final long WAIT_TIMEOUT_NS = 5_000_000_000L;

    private static volatile GpuMeshCompute instance;
    private static volatile boolean attachFailed;

    private final MemorySegment wgpuInstance;
    private final MemorySegment device;
    private final MemorySegment queue;
    private final Arena arena;
    private final String wgsl;

    private final MemorySegment shader;
    private final MemorySegment bindGroupLayout;
    private final MemorySegment pipelineLayout;
    private final MemoryPipeline meshPipeline;
    private final MemoryPipeline compactPipeline;
    private final MemoryPipeline sortPipeline;

    // One buffer per role, indexed by batch slot, so a whole batch runs as one
    // dispatch per stage (workgroup_id.y = slot) through one bind group.
    private final MemorySegment sectionsBuffer;
    private final MemorySegment countsBuffer;
    private final MemorySegment vertsBuffer;
    private final MemorySegment allocBuffer;
    private final MemorySegment jobsBuffer;
    private final MemorySegment sortedBuffer;
    private final MemorySegment denseBuffer;
    private final MemorySegment headerReadback;
    private MemorySegment timestampSet = MemorySegment.NULL;
    private MemorySegment timestampResolve = MemorySegment.NULL;
    private MemorySegment timestampReadback = MemorySegment.NULL;
    private float timestampPeriod = 1.0f;
    private final MemorySegment[] outputReadbacks = new MemorySegment[MAX_BATCH];
    private final MemorySegment sectionStaging;
    private final MemorySegment jobStaging;
    private final MemorySegment allocZero;

    private MemorySegment factsBuffer = MemorySegment.NULL;
    private MemorySegment modelsBuffer = MemorySegment.NULL;
    private MemorySegment quadsBuffer = MemorySegment.NULL;
    private MemorySegment lutBuffer = MemorySegment.NULL;
    private MemorySegment lutAoBuffer = MemorySegment.NULL;
    private MemorySegment storeBuffer = MemorySegment.NULL;
    private GpuSectionStore sectionStore;
    private MemorySegment bindGroup = MemorySegment.NULL;
    private long factsBytes;
    private long modelsBytes;
    private long quadsBytes;
    private boolean lutsUploaded;
    private int tableRevision = -1;
    private volatile boolean closed;
    private boolean loggedFirstDispatch;
    private static volatile int batchCount;
    private static volatile int batchSections;
    private static volatile int batchMax;
    private static volatile long batchWallNs;
    private final BlockingQueue<Request> pending = new LinkedBlockingQueue<>();
    private final Thread batchThread;

    /** Wrapper only used to make the three pipeline fields' ownership obvious. */
    private static final class MemoryPipeline {
        final MemorySegment handle;

        MemoryPipeline(MemorySegment handle) {
            this.handle = handle;
        }
    }

    private GpuMeshCompute(MemorySegment wgpuInstance, MemorySegment device, MemorySegment queue, Arena arena) {
        this.wgpuInstance = wgpuInstance;
        this.device = device;
        this.queue = queue;
        this.arena = arena;
        wgsl = loadWgsl();
        shader = createShader();

        bindGroupLayout = createBindGroupLayout();
        MemorySegment layoutList = arena.allocate(ValueLayout.ADDRESS, 1);
        layoutList.setAtIndex(ValueLayout.ADDRESS, 0, bindGroupLayout);
        MemorySegment pipelineDescriptorLayout = arena.allocate(WGPUPipelineLayoutDescriptor.layout()).fill((byte) 0);
        WGPUPipelineLayoutDescriptor.bindGroupLayoutCount(pipelineDescriptorLayout, 1);
        WGPUPipelineLayoutDescriptor.bindGroupLayouts(pipelineDescriptorLayout, layoutList);
        pipelineLayout = Wgpu.require(WebGPU.wgpuDeviceCreatePipelineLayout(device, pipelineDescriptorLayout),
                "mesh compute pipeline layout");
        meshPipeline = new MemoryPipeline(createPipeline("mesh_cells"));
        compactPipeline = new MemoryPipeline(createPipeline("compact_dense"));
        sortPipeline = new MemoryPipeline(createPipeline("sort_translucent"));

        sectionsBuffer = createBuffer(MAX_BATCH * (long) GpuMeshInput.SECTION_BYTES,
                Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh section inputs");
        countsBuffer = createBuffer(MAX_BATCH * COUNT_WORDS_PER_SLOT * 4L, Wgpu.BUFFER_USAGE_STORAGE, "mesh cell counts");
        vertsBuffer = createBuffer(POOL_VERTS * 7L * 4L, Wgpu.BUFFER_USAGE_STORAGE, "mesh cell vertex pool");
        allocBuffer = createBuffer(16L, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh vertex allocator");
        jobsBuffer = createBuffer(MAX_BATCH * JOB_WORDS * 4L,
                Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh jobs");
        sortedBuffer = createBuffer(MAX_BATCH * SORTED_WORDS * 4L,
                Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_SRC, "mesh sorted translucent");
        denseBuffer = createBuffer(MAX_BATCH * DENSE_WORDS * 4L,
                Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_SRC, "mesh dense output");
        allocZero = arena.allocate(16L, 4).fill((byte) 0);
        for (int i = 0; i < MAX_BATCH; i++) {
            outputReadbacks[i] = createBuffer((DENSE_WORDS + SORTED_WORDS) * 4L,
                    Wgpu.BUFFER_USAGE_MAP_READ | Wgpu.BUFFER_USAGE_COPY_DST, "mesh output readback " + i);
        }
        headerReadback = createBuffer(MAX_BATCH * 80L,
                Wgpu.BUFFER_USAGE_MAP_READ | Wgpu.BUFFER_USAGE_COPY_DST, "mesh output headers");
        if (GPU_TIME) {
            MemorySegment queryDescriptor = arena.allocate(WGPUQuerySetDescriptor.layout()).fill((byte) 0);
            WGPUQuerySetDescriptor.type(queryDescriptor, WebGPU.WGPUQueryType_Timestamp());
            WGPUQuerySetDescriptor.count(queryDescriptor, TS_COUNT);
            timestampSet = WebGPU.wgpuDeviceCreateQuerySet(device, queryDescriptor);
            if (!timestampSet.equals(MemorySegment.NULL)) {
                timestampResolve = createBuffer(TS_COUNT * 8L,
                        BUFFER_USAGE_QUERY_RESOLVE | Wgpu.BUFFER_USAGE_COPY_SRC, "mesh timestamp resolve");
                timestampReadback = createBuffer(TS_COUNT * 8L,
                        Wgpu.BUFFER_USAGE_MAP_READ | Wgpu.BUFFER_USAGE_COPY_DST, "mesh timestamp readback");
                timestampPeriod = WebGPU.wgpuQueueGetTimestampPeriod(queue);
            } else {
                System.err.println("[gpumesher] gputime requested but timestamp queries are unavailable");
            }
        }
        sectionStaging = arena.allocate(GpuMeshInput.SECTION_BYTES, 4);
        jobStaging = arena.allocate(JOB_WORDS * 4L, 4);
        if (residentEnabled()) {
            storeBuffer = createBuffer(GpuSectionStore.BUFFER_BYTES,
                    Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh section store");
            sectionStore = new GpuSectionStore(queue, storeBuffer,
                    arena.allocate(GpuSectionStore.SLOT_BYTES, 4));
        } else {
            storeBuffer = createBuffer(GpuSectionStore.SLOT_BYTES,
                    Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh section store dummy");
        }
        batchThread = new Thread(this::batchLoop, "gpumesher-compute");
        batchThread.setDaemon(true);
        batchThread.start();
    }

    public static synchronized void attach(MemorySegment wgpuInstance, MemorySegment device, MemorySegment queue, Arena arena) {
        if (instance != null || attachFailed) {
            return;
        }
        try {
            instance = new GpuMeshCompute(wgpuInstance, device, queue, arena);
            System.err.println("[gpumesher] compute pipeline active");
        } catch (Throwable t) {
            attachFailed = true;
            System.err.println("[gpumesher] compute initialization failed: " + t);
            t.printStackTrace();
        }
    }

    public static GpuMeshCompute get() {
        return instance;
    }

    /** Dev switches, read once: the chunk compile path queries them for every
     * section, and re-reading the properties file there cost about a
     * millisecond per compile. */
    private static final java.util.Properties DEV_PROPERTIES = loadDevProperties();
    private static final boolean VALIDATE = switchEnabled("validate", false);
    private static final boolean USE = switchEnabled("use", false);
    private static final boolean RESIDENT = switchEnabled("resident", true);
    private static final boolean RESIDENT_HALO = switchEnabled("residentHalo", false);
    private static final boolean ASYNC = switchEnabled("async", false);
    /** Opt-in GPU timestamps per mesh/compact/sort pass (bounded stats only). */
    private static final boolean GPU_TIME = switchEnabled("gputime", false);
    private static final int TS_COUNT = 6;
    private static final long BUFFER_USAGE_QUERY_RESOLVE = 0x200L;
    private static final java.util.concurrent.atomic.AtomicLongArray GPU_STAGE_NS =
            new java.util.concurrent.atomic.AtomicLongArray(3);
    private static final java.util.concurrent.atomic.AtomicLong GPU_STAGE_SECTIONS =
            new java.util.concurrent.atomic.AtomicLong();

    private static java.util.Properties loadDevProperties() {
        java.util.Properties properties = new java.util.Properties();
        java.io.File file = new java.io.File("rustvulkan-dev.properties");
        if (file.isFile()) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                properties.load(in);
            } catch (java.io.IOException | IllegalArgumentException ignored) {
            }
        }
        return properties;
    }

    /** {@code -Drustvulkan.gpumesher.<name>} wins over the dev properties file. */
    private static boolean switchEnabled(String name, boolean fallback) {
        String system = System.getProperty("rustvulkan.gpumesher." + name);
        if (system != null) {
            return Boolean.parseBoolean(system);
        }
        return Boolean.parseBoolean(DEV_PROPERTIES.getProperty("gpumesher." + name, String.valueOf(fallback)));
    }

    /** Opt-in live validation switch. Kept separate from the audit because it
     * performs blocking compute readback and is strictly a correctness probe. */
    public static boolean validationEnabled() {
        return VALIDATE;
    }

    /** Resident/halo A/B debug aid: with resident mode on, also fill the halo
     * arrays and re-dispatch each validated section through the halo path. */
    public static boolean residentHaloEnabled() {
        return RESIDENT_HALO;
    }

    /** GPU-resident world-section store (default on): raw halo states and
     * combined light come from uploaded sections instead of a per-compile
     * 18^3 input volume. Off keeps the captured-volume path for A/B checks. */
    public static boolean residentEnabled() {
        return RESIDENT;
    }

    /** Opt-in authoritative use of GPU output. Validation remains the safer
     * side-by-side probe; use skips CPU quad emission for dispatchable sections. */
    public static boolean useEnabled() {
        return USE;
    }

    /** Opt-in deferred completion: workers enqueue and finish the compile
     * without vertex bytes; the client-thread upload materializes the result.
     * Requires use mode; see docs/GPU_MESHER.md "Async completion". */
    public static boolean asyncEnabled() {
        return ASYNC;
    }

    private static String loadWgsl() {
        try (InputStream in = GpuMeshCompute.class.getResourceAsStream("/mesh_replay_gpu.wgsl")) {
            if (in == null) {
                throw new IllegalStateException("mesh_replay_gpu.wgsl resource missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("unable to read mesh compute shader", e);
        }
    }

    private MemorySegment createShader() {
        MemorySegment source = arena.allocate(WGPUShaderSourceWGSL.layout()).fill((byte) 0);
        WGPUChainedStruct.sType(WGPUShaderSourceWGSL.chain(source), WebGPU.WGPUSType_ShaderSourceWGSL());
        WGPUShaderSourceWGSL.code(source, Wgpu.stringView(arena, wgsl));
        MemorySegment descriptor = arena.allocate(WGPUShaderModuleDescriptor.layout()).fill((byte) 0);
        WGPUShaderModuleDescriptor.nextInChain(descriptor, source);
        return Wgpu.require(WebGPU.wgpuDeviceCreateShaderModule(device, descriptor), "mesh compute shader");
    }

    private MemorySegment createBindGroupLayout() {
        long stride = WGPUBindGroupLayoutEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(stride * 13).fill((byte) 0);
        for (int binding = 0; binding < 13; binding++) {
            MemorySegment entry = entries.asSlice(stride * binding, stride);
            WGPUBindGroupLayoutEntry.binding(entry, binding);
            WGPUBindGroupLayoutEntry.visibility(entry, Wgpu.SHADER_STAGE_COMPUTE);
            MemorySegment buffer = WGPUBindGroupLayoutEntry.buffer(entry);
            int type = binding <= 5 || binding == 8 || binding == 11 ? WebGPU.WGPUBufferBindingType_ReadOnlyStorage()
                    : WebGPU.WGPUBufferBindingType_Storage();
            WGPUBufferBindingLayout.type(buffer, type);
        }
        MemorySegment descriptor = arena.allocate(WGPUBindGroupLayoutDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupLayoutDescriptor.entryCount(descriptor, 13);
        WGPUBindGroupLayoutDescriptor.entries(descriptor, entries);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroupLayout(device, descriptor), "mesh compute bind layout");
    }

    private MemorySegment createPipeline(String entryPoint) {
        MemorySegment descriptor = arena.allocate(WGPUComputePipelineDescriptor.layout()).fill((byte) 0);
        WGPUComputePipelineDescriptor.layout(descriptor, pipelineLayout);
        MemorySegment compute = WGPUComputePipelineDescriptor.compute(descriptor);
        WGPUComputeState.module(compute, shader);
        WGPUComputeState.entryPoint(compute, Wgpu.stringView(arena, entryPoint));
        return Wgpu.require(WebGPU.wgpuDeviceCreateComputePipeline(device, descriptor),
                "mesh compute pipeline " + entryPoint);
    }

    private MemorySegment createBuffer(long bytes, long usage, String name) {
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.size(descriptor, bytes);
        WGPUBufferDescriptor.usage(descriptor, usage);
        WGPUBufferDescriptor.mappedAtCreation(descriptor, 0);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
    }

    private static void destroyBuffer(MemorySegment buffer) {
        if (buffer != null && !buffer.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBufferDestroy(buffer);
            WebGPU.wgpuBufferRelease(buffer);
        }
    }

    private void writeWords(MemorySegment buffer, int[] words) {
        if (words.length == 0) {
            return;
        }
        try (Arena upload = Arena.ofConfined()) {
            MemorySegment staging = upload.allocate((long) words.length * 4L, 4);
            MemorySegment.copy(words, 0, staging, ValueLayout.JAVA_INT, 0L, words.length);
            WebGPU.wgpuQueueWriteBuffer(queue, buffer, 0, staging, (long) words.length * 4L);
        }
    }

    /** Uploads LUTs once the texture atlas/colorizers exist, then uploads the
     * semantic tables whenever GpuMeshTable's revision changes. */
    private synchronized void ensureTables(GpuMeshTable table) {
        if (!lutsUploaded) {
            GpuMeshLuts.Packed luts = GpuMeshLuts.build();
            lutBuffer = createBuffer((long) luts.lw.length * 4L,
                    Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh lookup tables");
            lutAoBuffer = createBuffer((long) luts.lwao.length * 4L,
                    Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh lattice ao table");
            writeWords(lutBuffer, luts.lw);
            writeWords(lutAoBuffer, luts.lwao);
            lutsUploaded = true;
            tableRevision = -1;
        }
        int revision = table.revision();
        if (revision == tableRevision && !bindGroup.equals(MemorySegment.NULL)) {
            return;
        }
        GpuMeshTables.Packed packed = GpuMeshTables.pack(table);
        destroyBuffer(factsBuffer);
        destroyBuffer(modelsBuffer);
        destroyBuffer(quadsBuffer);
        // At least one record each: WGSL runtime-sized struct arrays reject a
        // binding smaller than one element, which an empty table (e.g. a first
        // batch with no model quads yet) would otherwise produce.
        factsBytes = Math.max(FACT_RECORD_BYTES, (long) packed.facts.length * 4L);
        modelsBytes = Math.max(MODEL_RECORD_BYTES, (long) packed.models.length * 4L);
        quadsBytes = Math.max(QUAD_RECORD_BYTES, (long) packed.quads.length * 4L);
        factsBuffer = createBuffer(factsBytes, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh facts table");
        modelsBuffer = createBuffer(modelsBytes, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh model table");
        quadsBuffer = createBuffer(quadsBytes, Wgpu.BUFFER_USAGE_STORAGE | Wgpu.BUFFER_USAGE_COPY_DST, "mesh quad table");
        writeWords(factsBuffer, packed.facts);
        writeWords(modelsBuffer, packed.models);
        writeWords(quadsBuffer, packed.quads);
        if (!bindGroup.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(bindGroup);
        }
        bindGroup = createBindGroup();
        tableRevision = revision;
    }

    private MemorySegment createBindGroup() {
        long stride = WGPUBindGroupEntry.layout().byteSize();
        MemorySegment entries = arena.allocate(stride * 13).fill((byte) 0);
        MemorySegment[] buffers = {
            factsBuffer, modelsBuffer, quadsBuffer, sectionsBuffer, lutBuffer, lutAoBuffer,
            countsBuffer, vertsBuffer, jobsBuffer, sortedBuffer, denseBuffer,
            storeBuffer, allocBuffer
        };
        long[] sizes = {
            factsBytes, modelsBytes, quadsBytes, bufferSize(sectionsBuffer),
            bufferSize(lutBuffer), bufferSize(lutAoBuffer), bufferSize(countsBuffer),
            bufferSize(vertsBuffer), bufferSize(jobsBuffer), bufferSize(sortedBuffer), bufferSize(denseBuffer),
            bufferSize(storeBuffer), bufferSize(allocBuffer)
        };
        for (int binding = 0; binding < 13; binding++) {
            MemorySegment entry = entries.asSlice(stride * binding, stride);
            WGPUBindGroupEntry.binding(entry, binding);
            WGPUBindGroupEntry.buffer(entry, buffers[binding]);
            WGPUBindGroupEntry.offset(entry, 0);
            WGPUBindGroupEntry.size(entry, sizes[binding]);
        }
        MemorySegment descriptor = arena.allocate(WGPUBindGroupDescriptor.layout()).fill((byte) 0);
        WGPUBindGroupDescriptor.layout(descriptor, bindGroupLayout);
        WGPUBindGroupDescriptor.entryCount(descriptor, 13);
        WGPUBindGroupDescriptor.entries(descriptor, entries);
        return Wgpu.require(WebGPU.wgpuDeviceCreateBindGroup(device, descriptor), "mesh compute bind group");
    }

    private static long bufferSize(MemorySegment buffer) {
        return WebGPU.wgpuBufferGetSize(buffer);
    }

    private static final class Request {
        final GpuMeshInput input;
        final GpuMeshTable table;
        final float cameraX;
        final float cameraY;
        final float cameraZ;
        final CompletableFuture<Result> future = new CompletableFuture<>();

        Request(GpuMeshInput input, GpuMeshTable table,
                float cameraX, float cameraY, float cameraZ) {
            this.input = input;
            this.table = table;
            this.cameraX = cameraX;
            this.cameraY = cameraY;
            this.cameraZ = cameraZ;
        }
    }

    /** RenderGlobal.loadRenderers: state facts (and everything derived from them) are stale. */
    public void invalidateStateCaches(GpuMeshTable table) {
        table.invalidateStateFacts();
        if (sectionStore != null) {
            sectionStore.requestReset();
        }
    }

    GpuSectionStore sectionStore() {
        return sectionStore;
    }

    /** Stamp ordering world reads against store marks; -1 when no store. */
    public static long storeChangeSeq() {
        GpuMeshCompute compute = get();
        GpuSectionStore store = compute == null ? null : compute.sectionStore();
        return store == null ? -1 : store.changeSeq();
    }

    /** Bounded mismatch diagnostic for the resident store; null when the
     * store is off or the world is gone. */
    public String verifyStore(GpuMeshInput input, GpuMeshTable table, com.rustvulkan.SectionWorld cpuWorld) {
        GpuSectionStore store = sectionStore;
        return store == null || !input.resident ? null : store.verifyAgainstWorld(input, table, cpuWorld);
    }

    /** Enqueues one eligible section on the dedicated compute coordinator and
     * waits for its batch. Chunk workers still receive a synchronous Result,
     * but independent sections now share the map-readback latency instead of
     * serializing behind one dispatcher lock. */
    public Result dispatch(GpuMeshInput input, GpuMeshTable table,
            float cameraX, float cameraY, float cameraZ) {
        return enqueue(input, table, cameraX, cameraY, cameraZ).await();
    }

    /** Non-blocking enqueue: the section joins the next coordinator batch and
     * the returned handle completes when its readback lands. Async compile
     * integration awaits the handle at upload time instead of in the worker. */
    public Handle enqueue(GpuMeshInput input, GpuMeshTable table,
            float cameraX, float cameraY, float cameraZ) {
        if (closed) {
            throw new IllegalStateException("mesh compute closed");
        }
        if (!input.dispatchable()) {
            throw new IllegalArgumentException("section is not GPU-dispatchable: " + input.firstIneligibility);
        }
        Request request = new Request(input, table, cameraX, cameraY, cameraZ);
        pending.add(request);
        return new Handle(request.future);
    }

    /** A pending GPU mesh result. Result bytes are valid only after the
     * future completes; {@link #await} blocks for that and rethrows failures
     * exactly as the synchronous dispatch did. */
    public static final class Handle {
        private final CompletableFuture<Result> future;

        Handle(CompletableFuture<Result> future) {
            this.future = future;
        }

        public boolean isDone() {
            return future.isDone();
        }

        public Result await() {
            try {
                return future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted waiting for GPU mesh", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException) {
                    throw (RuntimeException) cause;
                }
                if (cause instanceof Error) {
                    throw (Error) cause;
                }
                throw new IllegalStateException("GPU mesh dispatch failed", cause);
            }
        }
    }

    private void batchLoop() {
        while (!closed) {
            Request first;
            try {
                first = pending.take();
            } catch (InterruptedException e) {
                continue;
            }
            ArrayList<Request> batch = new ArrayList<>(MAX_BATCH);
            batch.add(first);
            long deadline = System.nanoTime() + BATCH_COLLECT_NS;
            while (batch.size() < MAX_BATCH) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0L) {
                    break;
                }
                try {
                    Request next = pending.poll(remaining, TimeUnit.NANOSECONDS);
                    if (next == null) {
                        break;
                    }
                    batch.add(next);
                } catch (InterruptedException e) {
                    break;
                }
            }
            processBatch(batch);
        }
    }

    /** Bounded diagnostic snapshot for JavaMesher's periodic audit line. The
     * counters are intentionally approximate; they are not semantic state. */
    private static String gpuStageStats() {
        long n = GPU_STAGE_SECTIONS.get();
        return n == 0 ? "" : String.format(java.util.Locale.ROOT,
                " gpuStageMs[mesh/compact/sort]=%.3f/%.3f/%.3f",
                GPU_STAGE_NS.get(0) / (n * 1.0e6), GPU_STAGE_NS.get(1) / (n * 1.0e6), GPU_STAGE_NS.get(2) / (n * 1.0e6));
    }

    public static String batchStats() {
        int batches = batchCount;
        if (batches == 0) {
            return " batches=0";
        }
        int sections = batchSections;
        return String.format(java.util.Locale.ROOT,
                " batches=%d avgSize=%.2f max=%d wall/section=%.3fms",
                batches, sections / (double) batches, batchMax,
                batchWallNs / (sections * 1.0e6)) + GpuSectionStore.uploadStats() + gpuStageStats();
    }

    /** Processes a batch by reusing the fixed mesh scratch in strict queue
     * order. Full fixed-capacity output first takes a device-local copy so the
     * next section can reuse scratch; only the populated vertex extent is then
     * copied into host readback. Copying several mostly-empty megabytes per
     * section otherwise cost far more than the mesh itself. */
    private void processBatch(ArrayList<Request> batch) {
        long batchStartNs = System.nanoTime();
        int count = batch.size();
        try {
            boolean trace = !loggedFirstDispatch;
            if (trace) {
                System.err.println("[gpumesher] first dispatch: uploading tables/input batch=" + count);
            }
            if (sectionStore != null) {
                sectionStore.beginBatch();
                for (int i = batch.size() - 1; i >= 0; i--) {
                    Request request = batch.get(i);
                    if (request.input.resident
                            && !sectionStore.prepare(request.input, request.table)) {
                        request.future.complete(Result.skipped());
                        batch.remove(i);
                    }
                }
                count = batch.size();
                if (count == 0) {
                    return;
                }
            }
            // After prepare: filling store slots registers facts for states first
            // seen in neighbour sections, and the shader must see those facts in
            // this same batch.
            ensureTables(batch.get(0).table);
            long uploadStartNs = System.nanoTime();
            for (int i = 0; i < count; i++) {
                writeSectionInput(i, batch.get(i));
            }
            encodeAndSubmitSections(count);
            long submitEndNs = System.nanoTime();

            int[][] denseHeaders = new int[count][DENSE_HEADER];
            int[][] sortedHeaders = new int[count][4];
            long headerBytes = count * 80L;
            try (Arena callbackArena = Arena.ofConfined()) {
                AtomicInteger status = new AtomicInteger(-1);
                MemorySegment callback = WGPUBufferMapCallback.allocate((mapStatus, message, userdata1, userdata2) ->
                        status.set(mapStatus), callbackArena);
                MemorySegment callbackInfo = callbackArena.allocate(WGPUBufferMapCallbackInfo.layout()).fill((byte) 0);
                WGPUBufferMapCallbackInfo.mode(callbackInfo, WebGPU.WGPUCallbackMode_AllowProcessEvents());
                WGPUBufferMapCallbackInfo.callback(callbackInfo, callback);
                WebGPU.wgpuBufferMapAsync(callbackArena, headerReadback, 1L, 0, headerBytes, callbackInfo);
                waitForMap(status);
                if (status.get() != WebGPU.WGPUMapAsyncStatus_Success()) {
                    throw new IllegalStateException("mesh header map status=" + status.get());
                }
                MemorySegment mappedHeader = Wgpu.require(
                        WebGPU.wgpuBufferGetConstMappedRange(headerReadback, 0, headerBytes),
                        "mesh header mapped range").reinterpret(headerBytes);
                int[] words = new int[count * 20];
                MemorySegment.copy(mappedHeader, ValueLayout.JAVA_INT, 0L, words, 0, words.length);
                WebGPU.wgpuBufferUnmap(headerReadback);
                for (int i = 0; i < count; i++) {
                    System.arraycopy(words, i * 20, denseHeaders[i], 0, DENSE_HEADER);
                    System.arraycopy(words, i * 20 + 16, sortedHeaders[i], 0, 4);
                }
            }

            if (!timestampSet.equals(MemorySegment.NULL)) {
                readTimestamps(count);
            }
            MemorySegment[][] staging = asyncEnabled() ? new MemorySegment[count][] : null;
            encodeAndSubmitOutputCopies(count, denseHeaders, sortedHeaders, staging);
            long outputSubmitEndNs = System.nanoTime();
            AtomicInteger[] statuses = new AtomicInteger[count];
            MemorySegment[] mapped = new MemorySegment[count];
            long bytes = (DENSE_WORDS + SORTED_WORDS) * 4L;
            try (Arena callbackArena = Arena.ofConfined()) {
                for (int i = 0; i < count; i++) {
                    statuses[i] = new AtomicInteger(-1);
                    AtomicInteger status = statuses[i];
                    MemorySegment callback = WGPUBufferMapCallback.allocate((mapStatus, message, userdata1, userdata2) ->
                            status.set(mapStatus), callbackArena);
                    MemorySegment callbackInfo = callbackArena.allocate(WGPUBufferMapCallbackInfo.layout()).fill((byte) 0);
                    WGPUBufferMapCallbackInfo.mode(callbackInfo, WebGPU.WGPUCallbackMode_AllowProcessEvents());
                    WGPUBufferMapCallbackInfo.callback(callbackInfo, callback);
                    WebGPU.wgpuBufferMapAsync(callbackArena, outputReadbacks[i], 1L, 0, bytes, callbackInfo);
                }
                waitForMaps(statuses);
                for (int i = 0; i < count; i++) {
                    int status = statuses[i].get();
                    if (status != WebGPU.WGPUMapAsyncStatus_Success()) {
                        throw new IllegalStateException("mesh readback map status=" + status);
                    }
                    mapped[i] = Wgpu.require(WebGPU.wgpuBufferGetConstMappedRange(outputReadbacks[i], 0, bytes),
                            "mesh mapped range").reinterpret(bytes);
                }
                long mapEndNs = System.nanoTime();
                long uploadEach = (submitEndNs - uploadStartNs) / count;
                long mapEach = Math.max(0L, (mapEndNs - submitEndNs) / count);
                for (int i = 0; i < count; i++) {
                    long copyStartNs = System.nanoTime();
                    Result result = Result.read(mapped[i], denseHeaders[i], sortedHeaders[i],
                            uploadEach, 0L, mapEach, 0L);
                    WebGPU.wgpuBufferUnmap(outputReadbacks[i]);
                    long copyEndNs = System.nanoTime();
                    Result completed = new Result(result, copyEndNs - copyStartNs);
                    if (staging != null && staging[i] != null) {
                        completed.staging = staging[i];
                    }
                    batch.get(i).future.complete(completed);
                }
            }
            long batchEndNs = System.nanoTime();
            batchSections += count;
            batchCount++;
            batchMax = Math.max(batchMax, count);
            batchWallNs += batchEndNs - batchStartNs;
            if (trace) {
                loggedFirstDispatch = true;
                System.err.println("[gpumesher] first dispatch: readback complete batch=" + count
                        + " totalMs=" + String.format(java.util.Locale.ROOT, "%.3f",
                            (System.nanoTime() - batchStartNs) / 1.0e6));
            }
        } catch (Throwable t) {
            for (Request request : batch) {
                request.future.completeExceptionally(t);
            }
        }
    }

    /** Profiling only: the header map has already waited for the batch, so
     * this extra round trip only reads back resolved values. */
    private void readTimestamps(int count) {
        long bytes = TS_COUNT * 8L;
        try (Arena callbackArena = Arena.ofConfined()) {
            AtomicInteger status = new AtomicInteger(-1);
            MemorySegment callback = WGPUBufferMapCallback.allocate((mapStatus, message, userdata1, userdata2) ->
                    status.set(mapStatus), callbackArena);
            MemorySegment callbackInfo = callbackArena.allocate(WGPUBufferMapCallbackInfo.layout()).fill((byte) 0);
            WGPUBufferMapCallbackInfo.mode(callbackInfo, WebGPU.WGPUCallbackMode_AllowProcessEvents());
            WGPUBufferMapCallbackInfo.callback(callbackInfo, callback);
            WebGPU.wgpuBufferMapAsync(callbackArena, timestampReadback, 1L, 0, bytes, callbackInfo);
            waitForMap(status);
            if (status.get() != WebGPU.WGPUMapAsyncStatus_Success()) {
                return;
            }
            MemorySegment mapped = Wgpu.require(WebGPU.wgpuBufferGetConstMappedRange(timestampReadback, 0, bytes),
                    "mesh timestamp range").reinterpret(bytes);
            for (int stage = 0; stage < 3; stage++) {
                long begin = mapped.get(ValueLayout.JAVA_LONG, stage * 16L);
                long end = mapped.get(ValueLayout.JAVA_LONG, stage * 16L + 8L);
                if (end > begin) {
                    GPU_STAGE_NS.addAndGet(stage, (long) ((end - begin) * (double) timestampPeriod));
                }
            }
            GPU_STAGE_SECTIONS.addAndGet(count);
            WebGPU.wgpuBufferUnmap(timestampReadback);
        }
    }

    private void waitForMap(AtomicInteger status) {
        long deadline = System.nanoTime() + WAIT_TIMEOUT_NS;
        while (status.get() < 0 && System.nanoTime() < deadline) {
            WebGPU.wgpuInstanceProcessEvents(wgpuInstance);
            WebGPU.wgpuDevicePoll(device, 0, MemorySegment.NULL);
            Thread.onSpinWait();
        }
        if (status.get() < 0) {
            throw new IllegalStateException("mesh readback map timed out");
        }
    }

    private void waitForMaps(AtomicInteger[] statuses) {
        long deadline = System.nanoTime() + WAIT_TIMEOUT_NS;
        boolean waiting = true;
        while (waiting && System.nanoTime() < deadline) {
            waiting = false;
            for (AtomicInteger status : statuses) {
                if (status.get() < 0) {
                    waiting = true;
                    break;
                }
            }
            if (waiting) {
                WebGPU.wgpuInstanceProcessEvents(wgpuInstance);
                WebGPU.wgpuDevicePoll(device, 0, MemorySegment.NULL);
                Thread.onSpinWait();
            }
        }
        if (waiting) {
            throw new IllegalStateException("mesh readback map timed out");
        }
    }

    /** Second copy wave: exact populated dense layer extents and sorted quads.
     * Headers were already read from the tiny first-wave header buffer, so the
     * host readback need not contain them. */
    private void encodeAndSubmitOutputCopies(int count, int[][] denseHeaders, int[][] sortedHeaders,
            MemorySegment[][] stagingOut) {
        MemorySegment encoder = MemorySegment.NULL;
        MemorySegment commandBuffer = MemorySegment.NULL;
        try (Arena submitArena = Arena.ofConfined()) {
            encoder = Wgpu.require(WebGPU.wgpuDeviceCreateCommandEncoder(device, MemorySegment.NULL), "mesh output encoder");
            for (int slot = 0; slot < count; slot++) {
                if (stagingOut != null) {
                    // Direct-output slice: copy each opaque layer into its own
                    // device-local staging buffer, so the upload can copy
                    // straight into the terrain arena without the bytes ever
                    // reaching the CPU. Per-layer buffers match the per-layer
                    // upload consumption exactly — uploads are independently
                    // cancellable, so sharing one buffer would leak or double-
                    // release. Ownership passes to the section's Result; the
                    // compute thread never releases them.
                    MemorySegment[] layerStaging = null;
                    for (int layer = 0; layer < 3; layer++) {
                        int words = Math.min(denseHeaders[slot][layer] * 7, DENSE_CAP * 7);
                        if (words == 0) {
                            continue;
                        }
                        MemorySegment staging = createBuffer(words * 4L,
                                Wgpu.BUFFER_USAGE_COPY_SRC | Wgpu.BUFFER_USAGE_COPY_DST, "mesh staging");
                        long offset = (DENSE_HEADER + layer * DENSE_CAP * 7) * 4L;
                        WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder,
                                denseBuffer, slot * DENSE_WORDS * 4L + offset, staging, 0, words * 4L);
                        if (layerStaging == null) {
                            layerStaging = new MemorySegment[3];
                        }
                        layerStaging[layer] = staging;
                    }
                    if (layerStaging != null) {
                        stagingOut[slot] = layerStaging;
                    }
                }
                for (int layer = 0; layer < 4; layer++) {
                    int words = Math.min(denseHeaders[slot][layer] * 7, DENSE_CAP * 7);
                    if (words == 0) {
                        continue;
                    }
                    long offset = (DENSE_HEADER + layer * DENSE_CAP * 7) * 4L;
                    WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder,
                            denseBuffer, slot * DENSE_WORDS * 4L + offset, outputReadbacks[slot], offset, words * 4L);
                }
                int quads = Math.min(sortedHeaders[slot][1], SORT_CAP);
                if (quads != 0) {
                    long sortedBase = DENSE_WORDS * 4L;
                    WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder,
                            sortedBuffer, slot * SORTED_WORDS * 4L + 16L, outputReadbacks[slot], sortedBase + 16L,
                            quads * 28L * 4L);
                }
            }
            commandBuffer = Wgpu.require(WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL), "mesh output command buffer");
            MemorySegment commands = submitArena.allocate(ValueLayout.ADDRESS, 1);
            commands.setAtIndex(ValueLayout.ADDRESS, 0, commandBuffer);
            WebGPU.wgpuQueueSubmit(queue, 1, commands);
        } finally {
            if (!commandBuffer.equals(MemorySegment.NULL)) {
                WebGPU.wgpuCommandBufferRelease(commandBuffer);
            }
            if (!encoder.equals(MemorySegment.NULL)) {
                WebGPU.wgpuCommandEncoderRelease(encoder);
            }
        }
    }

    private void writeSectionInput(int slot, Request request) {
        MemorySegment.copy(request.input.words, 0, sectionStaging, ValueLayout.JAVA_INT, 0L,
                request.input.words.length);
        WebGPU.wgpuQueueWriteBuffer(queue, sectionsBuffer, slot * (long) GpuMeshInput.SECTION_BYTES,
                sectionStaging, GpuMeshInput.SECTION_BYTES);

        jobStaging.set(ValueLayout.JAVA_INT, 0, slot * GpuMeshInput.SEC_STRIDE);
        jobStaging.set(ValueLayout.JAVA_INT, 4, request.input.origin.getX());
        jobStaging.set(ValueLayout.JAVA_INT, 8, request.input.origin.getY());
        jobStaging.set(ValueLayout.JAVA_INT, 12, request.input.origin.getZ());
        // BufferBuilder.sortVertexData receives camera + xOffset, where the
        // builder offset is the negative section origin. The addition is
        // performed in double precision before the float cast; mirroring that
        // exactly is required for equal-distance tie behaviour.
        float relativeCameraX = (float) ((double) request.cameraX - request.input.origin.getX());
        float relativeCameraY = (float) ((double) request.cameraY - request.input.origin.getY());
        float relativeCameraZ = (float) ((double) request.cameraZ - request.input.origin.getZ());
        jobStaging.set(ValueLayout.JAVA_INT, 16, Float.floatToRawIntBits(relativeCameraX));
        jobStaging.set(ValueLayout.JAVA_INT, 20, Float.floatToRawIntBits(relativeCameraY));
        jobStaging.set(ValueLayout.JAVA_INT, 24, Float.floatToRawIntBits(relativeCameraZ));
        // Bit 0: SEC_TINT carries host-resolved biome colours for grass/foliage/water.
        // Bit 1: resident mode — halo states/light read from the section store.
        // Bit 2: smooth lighting disabled — every cell uses the flat lighter.
        jobStaging.set(ValueLayout.JAVA_INT, 28, (request.input.resident ? 3 : 1)
                | (request.input.ambientOcclusion ? 0 : 4)
                // Bit 3: anaglyph 3D colour mixing.
                | (request.input.anaglyph ? 8 : 0));
        WebGPU.wgpuQueueWriteBuffer(queue, jobsBuffer, slot * JOB_WORDS * 4L, jobStaging, JOB_WORDS * 4L);
    }

    private void encodeAndSubmitSections(int count) {
        MemorySegment encoder = MemorySegment.NULL;
        MemorySegment pass = MemorySegment.NULL;
        MemorySegment commandBuffer = MemorySegment.NULL;
        try (Arena submitArena = Arena.ofConfined()) {
            encoder = Wgpu.require(WebGPU.wgpuDeviceCreateCommandEncoder(device, MemorySegment.NULL), "mesh encoder");
            WebGPU.wgpuQueueWriteBuffer(queue, allocBuffer, 0, allocZero, 16L);
            MemoryPipeline[] stages = {meshPipeline, compactPipeline, sortPipeline};
            int[] groups = {16, 1, 1};
            if (timestampSet.equals(MemorySegment.NULL)) {
                pass = Wgpu.require(WebGPU.wgpuCommandEncoderBeginComputePass(encoder, MemorySegment.NULL), "mesh compute pass");
                WebGPU.wgpuComputePassEncoderSetBindGroup(pass, 0, bindGroup, 0, MemorySegment.NULL);
                for (int stage = 0; stage < 3; stage++) {
                    WebGPU.wgpuComputePassEncoderSetPipeline(pass, stages[stage].handle);
                    WebGPU.wgpuComputePassEncoderDispatchWorkgroups(pass, groups[stage], count, 1);
                }
                WebGPU.wgpuComputePassEncoderEnd(pass);
                WebGPU.wgpuComputePassEncoderRelease(pass);
                pass = MemorySegment.NULL;
            } else {
                // Profiling: one pass per stage so each gets begin/end timestamps.
                for (int stage = 0; stage < 3; stage++) {
                    MemorySegment writes = submitArena.allocate(WGPUPassTimestampWrites.layout()).fill((byte) 0);
                    WGPUPassTimestampWrites.querySet(writes, timestampSet);
                    WGPUPassTimestampWrites.beginningOfPassWriteIndex(writes, stage * 2);
                    WGPUPassTimestampWrites.endOfPassWriteIndex(writes, stage * 2 + 1);
                    MemorySegment passDescriptor = submitArena.allocate(WGPUComputePassDescriptor.layout()).fill((byte) 0);
                    WGPUComputePassDescriptor.timestampWrites(passDescriptor, writes);
                    pass = Wgpu.require(WebGPU.wgpuCommandEncoderBeginComputePass(encoder, passDescriptor),
                            "mesh profiled pass");
                    WebGPU.wgpuComputePassEncoderSetBindGroup(pass, 0, bindGroup, 0, MemorySegment.NULL);
                    WebGPU.wgpuComputePassEncoderSetPipeline(pass, stages[stage].handle);
                    WebGPU.wgpuComputePassEncoderDispatchWorkgroups(pass, groups[stage], count, 1);
                    WebGPU.wgpuComputePassEncoderEnd(pass);
                    WebGPU.wgpuComputePassEncoderRelease(pass);
                    pass = MemorySegment.NULL;
                }
                WebGPU.wgpuCommandEncoderResolveQuerySet(encoder, timestampSet, 0, TS_COUNT, timestampResolve, 0);
                WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder, timestampResolve, 0, timestampReadback, 0,
                        TS_COUNT * 8L);
            }
            for (int slot = 0; slot < count; slot++) {
                WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder, denseBuffer, slot * DENSE_WORDS * 4L,
                        headerReadback, slot * 80L, DENSE_HEADER * 4L);
                WebGPU.wgpuCommandEncoderCopyBufferToBuffer(encoder, sortedBuffer, slot * SORTED_WORDS * 4L,
                        headerReadback, slot * 80L + 64L, 16L);
            }
            commandBuffer = Wgpu.require(WebGPU.wgpuCommandEncoderFinish(encoder, MemorySegment.NULL), "mesh command buffer");
            MemorySegment commands = submitArena.allocate(ValueLayout.ADDRESS, 1);
            commands.setAtIndex(ValueLayout.ADDRESS, 0, commandBuffer);
            WebGPU.wgpuQueueSubmit(queue, 1, commands);
        } finally {
            if (!pass.equals(MemorySegment.NULL)) {
                WebGPU.wgpuComputePassEncoderRelease(pass);
            }
            if (!commandBuffer.equals(MemorySegment.NULL)) {
                WebGPU.wgpuCommandBufferRelease(commandBuffer);
            }
            if (!encoder.equals(MemorySegment.NULL)) {
                WebGPU.wgpuCommandEncoderRelease(encoder);
            }
        }
    }


    public static final class Result {
        private final int[] layerVertices = new int[4];
        private final int[][] layerData = new int[4][];
        private final int sortedQuads;
        private final int[] sortedData;
        private final boolean overflow;
        /** Dispatch-time fallback: a needed neighbour slot was unavailable or
         * carried a state/light fact the shader cannot reproduce. JavaMesher
         * treats the section like a capture-time ineligible one. */
        private final boolean notDispatchable;
        public final long uploadNs;
        public final long encodeSubmitNs;
        public final long mapWaitNs;
        public final long resultCopyNs;
        /** Direct-output staging: one device-local buffer packing layers 0-2
         * contiguously, with per-layer byte offsets. Owned by the result;
         * whoever consumes it for an arena copy must call releaseStaging.
         * Null when async direct output is off or the section has no opaque
         * geometry. */
        private MemorySegment[] staging;

        public MemorySegment staging(int layer) {
            return staging == null || layer >= staging.length || staging[layer] == null
                    ? MemorySegment.NULL : staging[layer];
        }

        /** Single-owner consumption per layer: the first caller takes the
         * buffer reference and must release it after encoding the copy. */
        public synchronized MemorySegment takeStaging(int layer) {
            if (staging == null || layer >= staging.length) {
                return MemorySegment.NULL;
            }
            MemorySegment out = staging[layer];
            staging[layer] = null;
            return out == null ? MemorySegment.NULL : out;
        }

        /** Aborted-compile cleanup: releases any unconsumed staging buffers.
         * Safe to call in any case. */
        public synchronized void releaseStaging() {
            if (staging == null) {
                return;
            }
            for (int layer = 0; layer < staging.length; layer++) {
                MemorySegment buf = staging[layer];
                if (buf != null && !buf.equals(MemorySegment.NULL)) {
                    WebGPU.wgpuBufferRelease(buf);
                    staging[layer] = null;
                }
            }
        }

        /** Reads only the populated output extent from the mapped combined
         * readback. The fixed dense buffer is megabytes per section; copying
         * all of it for every compile cost more CPU than the mesh itself. */
        private Result(boolean notDispatchable) {
            this.notDispatchable = notDispatchable;
            sortedQuads = 0;
            sortedData = new int[0];
            overflow = false;
            uploadNs = encodeSubmitNs = mapWaitNs = resultCopyNs = 0L;
        }

        static Result skipped() {
            return new Result(true);
        }

        public boolean notDispatchable() {
            return notDispatchable;
        }

        private Result(MemorySegment mapped, int[] denseHeader, int[] sortedHeader,
                long uploadNs, long encodeSubmitNs, long mapWaitNs, long resultCopyNs) {
            this.notDispatchable = false;
            this.uploadNs = uploadNs;
            this.encodeSubmitNs = encodeSubmitNs;
            this.mapWaitNs = mapWaitNs;
            this.resultCopyNs = resultCopyNs;
            boolean overflowed = false;
            for (int layer = 0; layer < 4; layer++) {
                layerVertices[layer] = denseHeader[layer];
                int words = layerVertices[layer] * 7;
                int copyWords = Math.min(words, DENSE_CAP * 7);
                layerData[layer] = new int[copyWords];
                MemorySegment.copy(mapped, ValueLayout.JAVA_INT,
                        (DENSE_HEADER + layer * DENSE_CAP * 7) * 4L,
                        layerData[layer], 0, copyWords);
                overflowed |= denseHeader[4 + layer] != 0;
            }
            long sortedBase = DENSE_WORDS * 4L;
            sortedQuads = sortedHeader[1];
            sortedData = new int[Math.min(sortedQuads, SORT_CAP) * 28];
            MemorySegment.copy(mapped, ValueLayout.JAVA_INT, sortedBase + 16L,
                    sortedData, 0, sortedData.length);
            overflow = overflowed || sortedHeader[2] != 0;
        }

        /** Timing-only copy constructor: output arrays are shared, copyNanos
         * is measured after the initial read because the unmap must happen
         * before the next synchronized dispatch. */
        private Result(Result source, long copyNs) {
            this.notDispatchable = source.notDispatchable;
            System.arraycopy(source.layerVertices, 0, layerVertices, 0, 4);
            for (int layer = 0; layer < 4; layer++) {
                layerData[layer] = source.layerData[layer];
            }
            sortedQuads = source.sortedQuads;
            sortedData = source.sortedData;
            overflow = source.overflow;
            uploadNs = source.uploadNs;
            encodeSubmitNs = source.encodeSubmitNs;
            mapWaitNs = source.mapWaitNs;
            resultCopyNs = copyNs;
        }

        static Result read(MemorySegment mapped, int[] denseHeader, int[] sortedHeader,
                long uploadNs, long encodeSubmitNs, long mapWaitNs, long resultCopyNs) {
            return new Result(mapped, denseHeader, sortedHeader,
                    uploadNs, encodeSubmitNs, mapWaitNs, resultCopyNs);
        }

        public int layerVertices(int layer) {
            return layerVertices[layer];
        }

        public boolean overflowed() {
            return overflow;
        }

        /** Dense layer output as vertex words (seven words per vertex). */
        public int denseWord(int layer, int vertexWord) {
            return layerData[layer][vertexWord];
        }

        /** Layer data in BufferBuilder.addVertexData form. The array is owned
         * by this result; BufferBuilder copies it before this object can be
         * discarded. Layer 3 is the camera-sorted quad stream. */
        public int[] layerVertexData(int layer) {
            return layer == 3 ? sortedData : layerData[layer];
        }

        public int sortedQuads() {
            return sortedQuads;
        }

        /** Sorted translucent output as quad words (28 words per quad). */
        public int sortedWord(int quadWord) {
            return sortedData[quadWord];
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        destroyBuffer(factsBuffer);
        destroyBuffer(modelsBuffer);
        destroyBuffer(quadsBuffer);
        destroyBuffer(lutBuffer);
        destroyBuffer(lutAoBuffer);
        destroyBuffer(storeBuffer);
        destroyBuffer(countsBuffer);
        destroyBuffer(vertsBuffer);
        destroyBuffer(headerReadback);
        destroyBuffer(sectionsBuffer);
        destroyBuffer(allocBuffer);
        destroyBuffer(jobsBuffer);
        destroyBuffer(sortedBuffer);
        destroyBuffer(denseBuffer);
        if (!bindGroup.equals(MemorySegment.NULL)) {
            WebGPU.wgpuBindGroupRelease(bindGroup);
        }
        for (int i = 0; i < MAX_BATCH; i++) {
            destroyBuffer(outputReadbacks[i]);
        }
        WebGPU.wgpuComputePipelineRelease(meshPipeline.handle);
        WebGPU.wgpuComputePipelineRelease(compactPipeline.handle);
        WebGPU.wgpuComputePipelineRelease(sortPipeline.handle);
        WebGPU.wgpuPipelineLayoutRelease(pipelineLayout);
        WebGPU.wgpuBindGroupLayoutRelease(bindGroupLayout);
        WebGPU.wgpuShaderModuleRelease(shader);
    }
}
