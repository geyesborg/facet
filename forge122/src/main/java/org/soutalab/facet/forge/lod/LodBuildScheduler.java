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

    public record CompletedTile(long epoch, long tileKey, long seq, LodTileGeometryRaw raw) {}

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
     * key are discarded without consuming upload budget.
     */
    public int drainCompleted(LodBudgetLimits budget, java.util.function.Predicate<LodTileGeometryRaw> uploader) {
        long epoch = worldEpoch.get();
        int maxTiles = budget.maxUploadsPerFrame();
        long maxBytes = budget.maxUploadBytesPerFrame();
        int uploaded = 0;
        long bytes = 0L;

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
            }
        }
        return uploaded;
    }

    /** Advances the epoch and drops queued/stale results (called on world/dimension unload). */
    public void cancelAll() {
        worldEpoch.incrementAndGet();
        meshExecutor.getQueue().clear();
        completedQueue.clear();
        latestSubmitSeq.clear();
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
