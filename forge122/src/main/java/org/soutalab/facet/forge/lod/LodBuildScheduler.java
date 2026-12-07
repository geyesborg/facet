package org.soutalab.facet.forge.lod;

import org.soutalab.facet.core.lod.LodBudgetLimits;
import org.soutalab.facet.vulkan.terrain.lane4.LodTileGeometryRaw;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Background scheduler for Lane 4 (DESIGN-LANE4 §2.4, §2.5, K-L4-3):
 * <ul>
 *   <li>Meshing runs on a strictly bounded Platform Thread Pool
 *       ({@code min(2, max(1, (cores - 2) / 2))} threads, {@link Thread#MIN_PRIORITY}) so it
 *       never contends with Lane 1's {@code TerrainBuildScheduler}.</li>
 *   <li>Disk I/O ({@code .flod} read/write, singleplayer {@code .mca} read) runs on Java 25
 *       Virtual Threads ({@code facet-lod-io-*}).</li>
 *   <li>Meshing tasks are prioritized by {@code score = levelPriority * 1000 + (inFrustum ? 0 : 500) + distTiles}.</li>
 * </ul>
 */
public final class LodBuildScheduler implements AutoCloseable {

    private final ThreadPoolExecutor meshExecutor;
    private final ExecutorService ioExecutor;
    private final ThreadLocal<LodTileMesher.Scratch> mesherScratch =
            ThreadLocal.withInitial(LodTileMesher.Scratch::new);
    private final ThreadLocal<ColumnarSpan.DownsampleScratch> downsampleScratch =
            ThreadLocal.withInitial(ColumnarSpan.DownsampleScratch::new);

    private final ConcurrentLinkedQueue<CompletedTile> completedQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<Long, Long> latestSubmitSeq = new ConcurrentHashMap<>();
    private final AtomicLong submitSeq = new AtomicLong(0L);
    private final AtomicLong worldEpoch = new AtomicLong(1L);
    private final AtomicLong completedCount = new AtomicLong();
    private final AtomicLong totalMeshNanos = new AtomicLong();

    // Upload-refusal retry (0.3 harvest C1 / BH-25: a failed submission must always own a
    // re-submission path). A refused upload — tile-cap or slab exhaustion in the resident
    // store, or a backend that is not ready yet — is transient while the ring streams:
    // deferred slab frees complete and resident tiles evict. The completed geometry is
    // therefore held here and retried on the same cadence as the driver's incomplete-tile
    // rebuilds (500 ms, 60 attempts ≈ 30 s) instead of being discarded, which used to leave
    // a permanent hole: the driver keeps the tile key in its resident set, so a dropped
    // upload was never rescheduled.
    static final long UPLOAD_RETRY_MS = 500L;
    static final int UPLOAD_MAX_ATTEMPTS = 60;

    private final long uploadRetryMs;
    private final int uploadMaxAttempts;
    private final ConcurrentLinkedQueue<RetryTile> retryQueue = new ConcurrentLinkedQueue<>();
    private final AtomicLong refusedUploadCount = new AtomicLong();
    private final AtomicLong droppedUploadCount = new AtomicLong();

    public record CompletedTile(long epoch, long tileKey, long seq, LodTileGeometryRaw raw) {}

    private record RetryTile(CompletedTile tile, int attempts, long nextRetryMillis) {}

    private static final class PrioritizedMeshTask implements Runnable, Comparable<PrioritizedMeshTask> {
        final int score;
        final Runnable body;

        PrioritizedMeshTask(int score, Runnable body) {
            this.score = score;
            this.body = body;
        }

        @Override
        public void run() {
            body.run();
        }

        @Override
        public int compareTo(PrioritizedMeshTask o) {
            return Integer.compare(this.score, o.score);
        }
    }

    public LodBuildScheduler(int maxMeshThreads) {
        this(maxMeshThreads, UPLOAD_RETRY_MS, UPLOAD_MAX_ATTEMPTS);
    }

    LodBuildScheduler(int maxMeshThreads, long uploadRetryMs, int uploadMaxAttempts) {
        this.uploadRetryMs = uploadRetryMs;
        this.uploadMaxAttempts = uploadMaxAttempts;
        int threads = Math.max(1, Math.min(2, maxMeshThreads));
        AtomicInteger meshId = new AtomicInteger(1);
        ThreadFactory meshFactory = r -> {
            Thread t = new Thread(r, "facet-lod-mesh-" + meshId.getAndIncrement());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        };
        this.meshExecutor = new ThreadPoolExecutor(
                threads, threads,
                0L, TimeUnit.MILLISECONDS,
                new PriorityBlockingQueue<>(),
                meshFactory);
        this.ioExecutor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("facet-lod-io-", 0).factory());
    }

    public static int priorityScore(int lodLevel, boolean inFrustum, int distTiles) {
        return lodLevel * 1000 + (inFrustum ? 0 : 500) + Math.max(0, distTiles);
    }

    /** Submits a background I/O task (e.g. `.flod` persist/load or `.mca` read) on a Virtual Thread. */
    public void submitIo(Runnable task) {
        if (!ioExecutor.isShutdown()) {
            ioExecutor.execute(task);
        }
    }

    /**
     * Submits a prioritized tile mesh build. The {@code gridSupplier} runs on the worker thread
     * (assembling or downsampling columns from the LRU cache) and passes the resulting 32×32 grid
     * into {@link LodTileMesher#mesh}.
     */
    public void submitMesh(
            int lodLevel,
            int tileX,
            int tileZ,
            int tileOriginX,
            int tileOriginZ,
            int nearOverlapMask16,
            boolean inFrustum,
            int distTiles,
            LodPalette palette,
            Supplier<ColumnarSpan.ColumnGrid> gridSupplier) {
        if (meshExecutor.isShutdown()) {
            return;
        }
        long epoch = worldEpoch.get();
        long tileKey = LodTileGeometryRaw.tileKey(lodLevel, tileX, tileZ);
        long seq = submitSeq.incrementAndGet();
        latestSubmitSeq.put(tileKey, seq);
        int score = priorityScore(lodLevel, inFrustum, distTiles);
        meshExecutor.execute(new PrioritizedMeshTask(score, () -> {
            if (worldEpoch.get() != epoch || !isLatest(tileKey, seq)) {
                return;
            }
            long t0 = System.nanoTime();
            ColumnarSpan.ColumnGrid grid = gridSupplier.get();
            if (grid == null || worldEpoch.get() != epoch || !isLatest(tileKey, seq)) {
                return;
            }
            LodTileMesher.MeshedTile meshed = LodTileMesher.mesh(grid, palette, mesherScratch.get());
            long elapsed = System.nanoTime() - t0;
            totalMeshNanos.addAndGet(elapsed);
            completedCount.incrementAndGet();

            if (worldEpoch.get() != epoch || !isLatest(tileKey, seq)) {
                return;
            }
            LodTileGeometryRaw raw = new LodTileGeometryRaw(
                    lodLevel, tileX, tileZ,
                    tileOriginX, 0, tileOriginZ,
                    nearOverlapMask16,
                    meshed.opaqueWords(), meshed.opaqueQuadCount(),
                    meshed.translucentWords(), meshed.translucentQuadCount(),
                    meshed.minY(), meshed.maxY());
            completedQueue.add(new CompletedTile(epoch, tileKey, seq, raw));
        }));
    }

    private boolean isLatest(long tileKey, long seq) {
        Long latest = latestSubmitSeq.get(tileKey);
        return latest != null && latest == seq;
    }

    public ColumnarSpan.DownsampleScratch workerDownsampleScratch() {
        return downsampleScratch.get();
    }

    /**
     * Drains completed tile meshes on the render thread subject to {@link LodBudgetLimits}
     * per-frame tile and byte caps (§2.4 / §4.2). Stale superseded builds for the same tile
     * key are discarded without consuming upload budget. A refused upload is moved to the
     * retry queue (see {@link #UPLOAD_RETRY_MS}); use
     * {@link #drainCompleted(LodBudgetLimits, java.util.function.Predicate, java.util.function.LongConsumer)}
     * to be notified when a tile's retries are exhausted and its geometry is dropped.
     */
    public int drainCompleted(LodBudgetLimits budget, java.util.function.Predicate<LodTileGeometryRaw> uploader) {
        return drainCompleted(budget, uploader, key -> { });
    }

    /**
     * As {@link #drainCompleted(LodBudgetLimits, java.util.function.Predicate)}, plus a
     * callback for the one case a submission is finally dropped: a tile whose upload kept
     * being refused for {@link #UPLOAD_MAX_ATTEMPTS} retries. The callback receives the tile
     * key so the owner can untrack it (letting its ring scan reschedule the tile) instead of
     * the key claiming residency forever over a hole.
     */
    public int drainCompleted(LodBudgetLimits budget, java.util.function.Predicate<LodTileGeometryRaw> uploader,
                              java.util.function.LongConsumer onUploadDropped) {
        long epoch = worldEpoch.get();
        int maxTiles = budget.maxUploadsPerFrame();
        long maxBytes = budget.maxUploadBytesPerFrame();
        int uploaded = 0;
        long bytes = 0L;
        long now = System.currentTimeMillis();

        // Due upload retries first: they are the oldest outstanding submissions.
        int retrySnapshot = retryQueue.size();
        for (int i = 0; i < retrySnapshot && uploaded < maxTiles; i++) {
            RetryTile rt = retryQueue.poll();
            if (rt == null) {
                break;
            }
            CompletedTile ct = rt.tile();
            if (ct.epoch() != epoch || !isLatest(ct.tileKey(), ct.seq())) {
                continue; // superseded while waiting: the newer build owns the tile
            }
            if (rt.nextRetryMillis() > now) {
                retryQueue.add(rt);
                continue;
            }
            long tileBytes = ct.raw().totalBytes();
            if (uploaded > 0 && bytes + tileBytes > maxBytes) {
                retryQueue.add(rt);
                continue;
            }
            if (uploader.test(ct.raw())) {
                uploaded++;
                bytes += tileBytes;
            } else if (rt.attempts() + 1 >= uploadMaxAttempts) {
                droppedUploadCount.incrementAndGet();
                onUploadDropped.accept(ct.tileKey());
            } else {
                retryQueue.add(new RetryTile(ct, rt.attempts() + 1, now + uploadRetryMs));
            }
        }

        while (uploaded < maxTiles) {
            CompletedTile ct = completedQueue.peek();
            if (ct == null) {
                break;
            }
            if (ct.epoch() != epoch || !isLatest(ct.tileKey(), ct.seq())) {
                completedQueue.poll();
                continue;
            }
            long tileBytes = ct.raw().totalBytes();
            if (uploaded > 0 && bytes + tileBytes > maxBytes) {
                break;
            }
            completedQueue.poll();
            if (uploader.test(ct.raw())) {
                uploaded++;
                bytes += tileBytes;
            } else {
                refusedUploadCount.incrementAndGet();
                retryQueue.add(new RetryTile(ct, 1, now + uploadRetryMs));
            }
        }
        return uploaded;
    }

    /** Advances the epoch and drops queued/stale results (called on world/dimension unload). */
    public void cancelAll() {
        worldEpoch.incrementAndGet();
        meshExecutor.getQueue().clear();
        completedQueue.clear();
        retryQueue.clear();
        latestSubmitSeq.clear();
    }

    /** Uploads the resident store refused at first attempt (each one entered the retry queue). */
    public long refusedUploadCount() {
        return refusedUploadCount.get();
    }

    /** Tiles dropped after exhausting the upload retry budget. Must stay 0 in a healthy run. */
    public long droppedUploadCount() {
        return droppedUploadCount.get();
    }

    public int pendingRetryCount() {
        return retryQueue.size();
    }

    public long completedTileCount() {
        return completedCount.get();
    }

    public double averageMeshMillis() {
        long n = completedCount.get();
        return n == 0 ? 0.0 : (totalMeshNanos.get() / 1_000_000.0) / n;
    }

    public int pendingMeshTasks() {
        return meshExecutor.getQueue().size();
    }

    @Override
    public void close() {
        cancelAll();
        meshExecutor.shutdownNow();
        ioExecutor.shutdownNow();
    }
}
