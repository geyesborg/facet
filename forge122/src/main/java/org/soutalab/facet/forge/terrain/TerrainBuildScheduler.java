package org.soutalab.facet.forge.terrain;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The asynchronous build scheduler of the zero-based terrain lane (design section 2.4's thread
 * split): meshing runs on a platform-thread pool sized {@code cores - 2} (minimum 2) - the
 * mesher's SWAR passes and the snapshot fills are CPU work that must never park a virtual
 * thread's carrier - while cache and texture I/O runs on virtual threads, where blocking is
 * free.
 * <p>
 * Each platform worker owns one {@link SectionMesher} (thread-local scratch, no sharing), and
 * {@link MeshBuffers} circulate through a small pool: a build checks one out, the future's
 * consumer copies the geometry out and returns it through {@link #releaseBuffers}. Once the
 * pool is warm a build allocates nothing. The caller fills the snapshot (on whichever thread
 * owns the world read) and hands it over; the caller must not touch the snapshot until the
 * future completes.
 * <p>
 * Snapshots circulate through a pool of their own ({@link #acquireSnapshot} /
 * {@link #releaseSnapshot}): one snapshot is ~87.5 KB of arrays, and the driver used to
 * allocate a fresh one per build on the render thread. The caller hands the snapshot's
 * release to {@link #build(WorldSectionSnapshot, BlockFaceData, MesherOptions, Runnable, Runnable)}
 * as a worker-completion hook: the future completes (and can be cancelled) as soon as the
 * result is refused, while the hook runs on the mesh worker only after pre-mesh, meshing
 * and staging are finished with the live working state. Registering the release on the
 * future's completion instead would free the snapshot while the worker was still reading
 * it, because {@link CompletableFuture#cancel} completes immediately. The render-light
 * rule also runs here, at the head of each build: it is pure snapshot-array work, so it
 * belongs on the worker, not in the render thread's fill (S2-b-perf CPU-3, discharging
 * D-V040-5).
 */
public final class TerrainBuildScheduler implements AutoCloseable {
    private final ExecutorService meshPool;
    private final ExecutorService ioPool;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ThreadLocal<SectionMesher> meshers = ThreadLocal.withInitial(SectionMesher::new);
    private final java.util.concurrent.ConcurrentLinkedQueue<MeshBuffers> bufferPool =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.concurrent.ConcurrentLinkedQueue<WorldSectionSnapshot> snapshotPool =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final AtomicInteger pooledBuffers = new AtomicInteger();
    private final AtomicInteger pooledSnapshots = new AtomicInteger();
    private final int maxPooledBuffers;
    private final int maxPooledSnapshots;
    private final java.util.concurrent.ConcurrentLinkedQueue<RawSectionNeighborhood> rawPool =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    /**
     * The optional post-mesh staging hook (final-form Step 5): invoked on the mesh
     * worker after the face buckets and translucent metadata are prepared, before
     * the future completes, so the drain can take the build's staged form. The
     * hook must never throw; a build it declines simply travels unstaged.
     */
    private volatile Consumer<MeshBuffers> buildStager;
    private final ThreadLocal<byte[][]> lightRuleScratch = ThreadLocal.withInitial(() ->
            new byte[][]{new byte[WorldSectionSnapshot.VOLUME], new byte[WorldSectionSnapshot.VOLUME]});
    private final int meshThreads;
    // Per-build timing instrument (q-facet-v040-1834): queue wait / preMesh / mesh service,
    // aggregated lock-free; read by the driver census via buildTimingCensusFragment().
    private final java.util.concurrent.atomic.AtomicLong timingDone=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timingQueueWaitNanos=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timingQueueWaitMaxNanos=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timingPreMeshNanos=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timingMeshNanos=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timingMeshMaxNanos=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timingCancelledQueued=new java.util.concurrent.atomic.AtomicLong();

    public TerrainBuildScheduler() {
        this(Math.max(2, Runtime.getRuntime().availableProcessors() - 2));
    }

    public TerrainBuildScheduler(int meshThreads) {
        if (meshThreads < 1) {
            throw new IllegalArgumentException("the mesher pool keeps at least 1 thread: " + meshThreads);
        }
        this.meshThreads = meshThreads;
        this.maxPooledBuffers = Math.max(4, meshThreads * 2);
        this.maxPooledSnapshots = Math.max(8, meshThreads * 4);

        this.meshPool = Executors.newFixedThreadPool(meshThreads, platformFactory("facet-terrain-mesh"));
        this.ioPool = Executors.newThreadPerTaskExecutor(virtualFactory("facet-terrain-io"));
    }

    private static ThreadFactory platformFactory(String prefix) {
        AtomicInteger next = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + next.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static ThreadFactory virtualFactory(String prefix) {
        AtomicInteger next = new AtomicInteger();
        return runnable -> Thread.ofVirtual()
                .name(prefix + "-" + next.incrementAndGet())
                .unstarted(runnable);
    }

    public int meshThreads() {
        return meshThreads;
    }

    /**
     * Checks a snapshot out of the pool (allocating only while the pool is cold). The caller
     * fills it and hands it to {@link #build}; see the class doc for how it comes back.
     */
    public WorldSectionSnapshot acquireSnapshot() {
        WorldSectionSnapshot snapshot = snapshotPool.poll();
        if (snapshot != null) {
            pooledSnapshots.decrementAndGet();
            return snapshot;
        }
        return new WorldSectionSnapshot();
    }

    /** Returns a snapshot to the pool, bounded by {@link #maxPooledSnapshots} so bursts cannot pin unbounded heap. */
    public void releaseSnapshot(WorldSectionSnapshot snapshot) {
        if (snapshot != null && pooledSnapshots.incrementAndGet() <= maxPooledSnapshots) {
            snapshotPool.offer(snapshot);
        } else if (snapshot != null) {
            pooledSnapshots.decrementAndGet();
        }
    }

    RawSectionNeighborhood acquireRawNeighborhood() {
        RawSectionNeighborhood raw = rawPool.poll();
        return raw != null ? raw : new RawSectionNeighborhood();
    }

    void releaseRawNeighborhood(RawSectionNeighborhood raw) {
        if (raw != null) {
            rawPool.offer(raw);
        }
    }

    /**
     * Meshes one filled snapshot on the platform pool. The future's {@link MeshBuffers} are
     * checked out of the pool: the consumer copies the geometry out (the store does, on the
     * render thread) and returns them through {@link #releaseBuffers}. The snapshot's
     * render-light rule is applied first, on the worker, over thread-local scratch.
     * <p>
     * The checkout carries the same completion guarantee the snapshot side has always
     * had: on success the buffers travel with the future, on failure they return here,
     * and on cancellation they return at whichever seat refuses them - a build cancelled
     * while queued checks nothing out, and a build cancelled while meshing returns its
     * buffers when its late completion is refused (F-7). No path strands a checked-out
     * {@link MeshBuffers} outside the pool.
     */
    public CompletableFuture<MeshBuffers> build(WorldSectionSnapshot snapshot, BlockFaceData data,
                                                MesherOptions options) {
        return build(snapshot, data, options, null, null);
    }

    public CompletableFuture<MeshBuffers> build(WorldSectionSnapshot snapshot, BlockFaceData data,
                                                MesherOptions options, Runnable preMesh) {
        return build(snapshot, data, options, preMesh, null);
    }

    /**
     * Meshes one filled snapshot on the platform pool, with an optional worker-side
     * resource-release hook.
     * <p>
     * {@code releaseResources}, when non-null, runs exactly once on whichever thread
     * owns the build's last use of {@code snapshot} and its caller-owned working
     * state: in the worker's {@code finally} after pre-mesh, meshing, staging and
     * buffer return have finished, including the cancelled-while-queued early return
     * and the exceptional path; if the executor refuses the task or the scheduler is
     * closed, it runs before that rejection is thrown. The hook must not throw. A
     * cancelled future completes at the cancel seat so the render side stops waiting,
     * but this hook fires only after the worker is done, so the snapshot and any raw
     * neighbourhood the caller guards cannot be returned to their pools while the
     * worker is still reading them.
     */
    public CompletableFuture<MeshBuffers> build(WorldSectionSnapshot snapshot, BlockFaceData data,
                                                MesherOptions options, Runnable preMesh,
                                                Runnable releaseResources) {
        return build(snapshot, data, options, preMesh, releaseResources, null);
    }

    /**
     * Per-build staging form: {@code issueStager}, when non-null, is captured at
     * issue time and runs on the mesh worker instead of the scheduler-wide default.
     * The driver uses this to bind each build to the backend generation it was
     * issued against, so a build that outlives a world/backend switch never stages
     * into a newer backend's pool.
     */
    public CompletableFuture<MeshBuffers> build(WorldSectionSnapshot snapshot, BlockFaceData data,
                                                MesherOptions options, Runnable preMesh,
                                                Runnable releaseResources,
                                                Consumer<MeshBuffers> issueStager) {
        CompletableFuture<MeshBuffers> future = new CompletableFuture<>();
        final long enqueuedNanos = System.nanoTime();
        final Consumer<MeshBuffers> stager = issueStager != null ? issueStager : buildStager;
        MeshTask task = new MeshTask(future, snapshot, data, options, preMesh,
                releaseResources, stager, enqueuedNanos);
        try {
            if (closed.get()) {
                throw new IllegalStateException("TerrainBuildScheduler is closed");
            }
            meshPool.execute(task);
        } catch (RuntimeException | Error rejected) {
            task.releaseResourcesOnce();
            throw rejected;
        }
        return future;
    }

    /**
     * One submitted build: its body, its future, and the exactly-once release of the
     * caller-owned resources. The worker's {@code finally} and every seat that abandons
     * the task before it runs (closed rejection, executor refusal, the interrupt drain
     * in {@link #close}) all funnel through {@link #releaseResourcesOnce}, so the hook
     * runs once whichever seat owns the build's last use.
     */
    private final class MeshTask implements Runnable {
        private final CompletableFuture<MeshBuffers> future;
        private final WorldSectionSnapshot snapshot;
        private final BlockFaceData data;
        private final MesherOptions options;
        private final Runnable preMesh;
        private final Runnable releaseResources;
        private final Consumer<MeshBuffers> stager;
        private final long enqueuedNanos;
        private final AtomicBoolean released = new AtomicBoolean();

        MeshTask(CompletableFuture<MeshBuffers> future, WorldSectionSnapshot snapshot,
                 BlockFaceData data, MesherOptions options, Runnable preMesh,
                 Runnable releaseResources, Consumer<MeshBuffers> stager,
                 long enqueuedNanos) {
            this.future = future;
            this.snapshot = snapshot;
            this.data = data;
            this.options = options;
            this.preMesh = preMesh;
            this.releaseResources = releaseResources;
            this.stager = stager;
            this.enqueuedNanos = enqueuedNanos;
        }

        void releaseResourcesOnce() {
            if (releaseResources != null && released.compareAndSet(false, true)) {
                releaseResources.run();
            }
        }

        /**
         * Drains a task that was still queued when close was interrupted: completes
         * its future as cancelled so no caller waits on it, and runs its release hook
         * because the task body will never run.
         */
        void cancelQueued() {
            future.cancel(false);
            timingCancelledQueued.incrementAndGet();
            releaseResourcesOnce();
        }

        @Override
        public void run() {
            try {
                final long startedNanos = System.nanoTime();
                long queueWait = startedNanos - enqueuedNanos;
                timingQueueWaitNanos.addAndGet(queueWait);
                timingQueueWaitMaxNanos.accumulateAndGet(queueWait, Math::max);
                if (future.isCancelled()) {
                    timingCancelledQueued.incrementAndGet();
                    // Cancelled while queued: nothing is checked out, nothing to return.
                    return;
                }
                MeshBuffers out = bufferPool.poll();
                if (out != null) {
                    pooledBuffers.decrementAndGet();
                } else {
                    out = new MeshBuffers();
                }
                long preMeshNanos = 0L;
                try {
                    if (preMesh != null) {
                        long preMeshStart = System.nanoTime();
                        preMesh.run();
                        preMeshNanos = System.nanoTime() - preMeshStart;
                    }
                    byte[][] scratch = lightRuleScratch.get();
                    snapshot.applyRenderLightRule(scratch[0], scratch[1]);
                    meshers.get().mesh(snapshot, data, options, out);
                    out.prepareFaceBuckets();
                    out.prepareTranslucentMeta();
                    if (stager != null) {
                        stager.accept(out);
                    }
                    if (out.stagedUpload() == null) {
                        // UMA / unstaged raw upload path: precompute 64-quad cluster bounds
                        // on the mesh worker thread (non-UMA staged path computes them inside
                        // StagedSectionUpload and stays unchanged).
                        out.prepareClusterBounds();
                    }
                } catch (RuntimeException | Error failure) {
                    // A build that throws after the checkout returns its buffers here
                    // (BH7-2): the future completes exceptionally and the drain has no
                    // handle on them, so without this they leaked out of the pool on
                    // every failed build. Reuse is safe: mesh() resets the counts
                    // before writing anything, and consumers read only a successful
                    // build's counts. Neither callee declares a checked exception, so
                    // RuntimeException | Error covers every way this can throw.
                    releaseBuffers(out);
                    future.completeExceptionally(failure);
                    return;
                }
                long meshNanos = System.nanoTime() - startedNanos - preMeshNanos;
                timingPreMeshNanos.addAndGet(preMeshNanos);
                timingMeshNanos.addAndGet(meshNanos);
                timingMeshMaxNanos.accumulateAndGet(meshNanos, Math::max);
                timingDone.incrementAndGet();
                if (!future.complete(out)) {
                    // Cancelled while meshing (F-7): the future refuses the buffers, so
                    // they return to the pool here instead of being dropped with the
                    // refused completion.
                    releaseBuffers(out);
                }
            } finally {
                releaseResourcesOnce();
            }
        }
    }

    /**
     * Census fragment for the per-build timing instrument: averages/maxima over completed builds, in
     * whole ms (kept for existing readers) and in microseconds with one decimal ({@code ...Us...}).
     * A mesh build is usually well under 1 ms, so the ms averages round to 0; the us fields carry
     * the figure.
     */
    public String buildTimingCensusFragment() {
        long done = timingDone.get();
        if (done == 0) {
            return " meshDone=0 meshCancelledQueued=" + timingCancelledQueued.get();
        }
        long queueWait = timingQueueWaitNanos.get();
        long preMesh = timingPreMeshNanos.get();
        long service = timingMeshNanos.get();
        return " meshDone=" + done
                + " meshQueueWaitMsAvg=" + (queueWait / done / 1_000_000L)
                + " meshQueueWaitMsMax=" + (timingQueueWaitMaxNanos.get() / 1_000_000L)
                + " meshPreMeshMsAvg=" + (preMesh / done / 1_000_000L)
                + " meshServiceMsAvg=" + (service / done / 1_000_000L)
                + " meshServiceMsMax=" + (timingMeshMaxNanos.get() / 1_000_000L)
                + " meshQueueWaitUsAvg=" + formatMicros(queueWait / done)
                + " meshQueueWaitUsMax=" + formatMicros(timingQueueWaitMaxNanos.get())
                + " meshPreMeshUsAvg=" + formatMicros(preMesh / done)
                + " meshServiceUsAvg=" + formatMicros(service / done)
                + " meshServiceUsMax=" + formatMicros(timingMeshMaxNanos.get())
                + " meshCancelledQueued=" + timingCancelledQueued.get();
    }

    /** Nanoseconds as microseconds with one truncated decimal, e.g. 123_456 gives "123.4". */
    static String formatMicros(long nanos) {
        long tenths = Math.max(0L, nanos) / 100L;
        return (tenths / 10L) + "." + (tenths % 10L);
    }

    /** Returns buffers to the pool after the consumer has copied the geometry out, bounded by {@link #maxPooledBuffers}. */
    public void releaseBuffers(MeshBuffers buffers) {
        if (buffers != null) {
            // A staged form the drain never consumed (a refused or cancelled build)
            // returns its chunk here; a consumed one is a no-op (Step 5, UO-2).
            buffers.discardStagedUpload();
            buffers.clearTranslucentMeta();
            buffers.clearPrecomputedClusterBounds();
            if (pooledBuffers.incrementAndGet() <= maxPooledBuffers) {
                bufferPool.offer(buffers);
            } else {
                pooledBuffers.decrementAndGet();
            }
        }
    }

    /**
     * Installs the optional scheduler-wide post-mesh staging hook (final-form Step 5);
     * it is captured at build issue time. A per-build hook passed to
     * {@link #build(WorldSectionSnapshot, BlockFaceData, MesherOptions, Runnable, Runnable, Consumer)}
     * overrides it.
     */
    public void setBuildStager(Consumer<MeshBuffers> stager) {
        this.buildStager = stager;
    }

    /** Runs cache/texture I/O on the virtual-thread executor (blocking is free there). */
    public <T> CompletableFuture<T> io(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, ioPool);
    }

    public ExecutorService ioExecutor() {
        return ioPool;
    }

    public ExecutorService meshExecutor() {
        return meshPool;
    }

    /** Whether close has stopped accepting new builds and I/O tasks. */
    public boolean isClosed() {
        return closed.get();
    }

    /**
     * Stops accepting new work and waits for every already-submitted mesh and I/O
     * task to finish before returning. On an interrupt the waiting caller asks the
     * pools to interrupt their workers, drains mesh builds still queued by cancelling
     * their futures and running their resource-release hooks, and keeps waiting until
     * the pools terminate, so no old worker can still be using the scheduler or a
     * captured staging context after close returns.
     */
    @Override
    public void close() {
        closed.set(true);
        meshPool.shutdown();
        ioPool.shutdown();
        boolean interrupted = false;
        while (!meshPool.isTerminated() || !ioPool.isTerminated()) {
            try {
                if (!meshPool.isTerminated()) {
                    meshPool.awaitTermination(100L, TimeUnit.MILLISECONDS);
                }
                if (!ioPool.isTerminated()) {
                    ioPool.awaitTermination(100L, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                interrupted = true;
                for (Runnable abandoned : meshPool.shutdownNow()) {
                    if (abandoned instanceof MeshTask task) {
                        task.cancelQueued();
                    }
                }
                ioPool.shutdownNow();
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
