package org.soutalab.facet.impl.render.particle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Thread-safety boundary and bounded async tick dispatcher for particles (issue #429 section 12).
 * <p>
 * Issue #429 section 12 identifies thread safety as the primary design constraint: mod particles frequently
 * mutate external containers, spawn child particles, or read non-thread-safe world state during
 * {@code onUpdate()}, which is why AsyncParticles itself reverted its default to synchronous execution.
 * <p>
 * This policy enforces three invariants:
 * <ol>
 *   <li><b>Default synchronous:</b> async ticking is off by default ({@code asyncTickEnabled = false}) and
 *   must be explicitly enabled in configuration.</li>
 *   <li><b>Exact-class allowlist only:</b> eligibility is checked by exact class name equality against a
 *   curated set of pure-physics vanilla particle classes (never {@code instanceof} / superclass matching),
 *   so any mod subclass overriding {@code onUpdate()} is unconditionally routed to synchronous execution on
 *   the client main thread.</li>
 *   <li><b>Batch threshold:</b> when the number of eligible particles is below {@link #MIN_ASYNC_BATCH},
 *   they run synchronously to avoid dispatch overhead outweighing the tick work.</li>
 * </ol>
 */
public final class FacetParticleTickPolicy {

    /** Minimum eligible particle count before fanning out to a worker executor. */
    public static final int MIN_ASYNC_BATCH = 64;

    /** Default number of async-eligible particles grouped per worker task. */
    public static final int DEFAULT_ASYNC_CHUNK_SIZE = 32;

    private static final class DefaultExecutorHolder {
        private static final int THREADS = Math.max(2,
                Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        private static final ExecutorService POOL = Executors.newFixedThreadPool(THREADS, runnable -> {
            Thread thread = new Thread(runnable, "facet-particle-tick");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Lazy daemon worker pool for async particle ticking. Only initialized when async ticking is enabled
     * and a layer queue meets the batch threshold; default-OFF sessions never spawn worker threads.
     */
    public static Executor defaultExecutor() {
        return DefaultExecutorHolder.POOL;
    }

    /**
     * Exact class names of vanilla 1.12.2 particles whose {@code onUpdate()} performs only particle-local
     * kinematics/age updates (no child spawning, no world mutation, no external container writes).
     * Particles that spawn children or mutate external state (e.g. {@code ParticleLava},
     * {@code ParticleFirework}, {@code ParticleExplosionHuge}) are deliberately excluded.
     */
    public static final Set<String> SAFE_VANILLA_PARTICLE_CLASSES = Set.of(
            "net.minecraft.client.particle.ParticleSmokeNormal",
            "net.minecraft.client.particle.ParticleSmokeLarge",
            "net.minecraft.client.particle.ParticleFlame",
            "net.minecraft.client.particle.ParticleCrit",
            "net.minecraft.client.particle.ParticleRedstone",
            "net.minecraft.client.particle.ParticlePortal",
            "net.minecraft.client.particle.ParticleSpell",
            "net.minecraft.client.particle.ParticleHeart",
            "net.minecraft.client.particle.ParticleCloud",
            "net.minecraft.client.particle.ParticleSuspendedTown",
            "net.minecraft.client.particle.ParticleNote",
            "net.minecraft.client.particle.ParticleBubble"
    );

    private volatile boolean asyncTickEnabled;
    private final Set<String> allowlist;
    private final int minAsyncBatch;
    private final AtomicLong asyncBatchesDispatched = new AtomicLong();
    private final AtomicLong asyncParticlesTicked = new AtomicLong();
    private final AtomicLong syncParticlesTicked = new AtomicLong();
    private final AtomicLong workerFaults = new AtomicLong();

    public FacetParticleTickPolicy() {
        this(false, SAFE_VANILLA_PARTICLE_CLASSES, MIN_ASYNC_BATCH);
    }

    public FacetParticleTickPolicy(boolean asyncTickEnabled, Set<String> allowlist, int minAsyncBatch) {
        this.asyncTickEnabled = asyncTickEnabled;
        this.allowlist = allowlist == null ? Set.of() : Set.copyOf(allowlist);
        this.minAsyncBatch = Math.max(1, minAsyncBatch);
    }

    public void setAsyncTickEnabled(boolean enabled) {
        this.asyncTickEnabled = enabled;
    }

    public boolean asyncTickEnabled() {
        return asyncTickEnabled;
    }

    /**
     * Exact-class allowlist check. Never walks superclasses, so a mod subclass of an allowlisted vanilla
     * particle is always classified as synchronous-only.
     */
    public boolean isAsyncEligibleClass(Class<?> particleClass) {
        return particleClass != null && allowlist.contains(particleClass.getName());
    }

    /** Exact class-name check for tests and diagnostics that do not load Minecraft classes. */
    public boolean isAsyncEligibleClassName(String className) {
        return className != null && allowlist.contains(className);
    }

    public record Partition<T>(List<T> asyncEligible, List<T> syncRequired) {
    }

    /**
     * Splits a tick's particles into async-eligible and sync-required buckets. When async ticking is
     * disabled or fewer than {@link #minAsyncBatch} particles qualify, all particles go to
     * {@code syncRequired}.
     */
    public <T> Partition<T> partition(List<T> particles, Function<T, String> classNameOf) {
        if (particles == null || particles.isEmpty()) {
            return new Partition<>(Collections.emptyList(), Collections.emptyList());
        }
        if (!asyncTickEnabled) {
            return new Partition<>(Collections.emptyList(), new ArrayList<>(particles));
        }
        List<T> asyncBucket = new ArrayList<>();
        List<T> syncBucket = new ArrayList<>();
        for (T particle : particles) {
            String name = particle == null ? null : classNameOf.apply(particle);
            if (isAsyncEligibleClassName(name)) {
                asyncBucket.add(particle);
            } else {
                syncBucket.add(particle);
            }
        }
        if (asyncBucket.size() < minAsyncBatch) {
            syncBucket.addAll(asyncBucket);
            return new Partition<>(Collections.emptyList(), syncBucket);
        }
        return new Partition<>(asyncBucket, syncBucket);
    }

    /**
     * Runs {@code asyncTasks} in bounded chunks on {@code executor} and joins before returning so the
     * render phase observes a completed tick. Any worker exception is counted in {@link #workerFaults()}
     * rather than silently dropped.
     */
    public void executeAsync(List<Runnable> asyncTasks, Executor executor, int chunkSize) {
        if (asyncTasks == null || asyncTasks.isEmpty()) {
            return;
        }
        int step = Math.max(1, chunkSize);
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (int start = 0; start < asyncTasks.size(); start += step) {
            int from = start;
            int to = Math.min(asyncTasks.size(), start + step);
            asyncBatchesDispatched.incrementAndGet();
            futures.add(CompletableFuture.runAsync(() -> {
                for (int i = from; i < to; i++) {
                    try {
                        asyncTasks.get(i).run();
                        asyncParticlesTicked.incrementAndGet();
                    } catch (RuntimeException fault) {
                        workerFaults.incrementAndGet();
                    }
                }
            }, executor));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }

    /**
     * Ticks one {@code ParticleManager} layer queue under this policy using the lazy daemon worker pool.
     *
     * @see #tickQueue(Queue, Function, Consumer, Consumer, Predicate, Executor)
     */
    public <T> boolean tickQueue(
            Queue<T> queue,
            Function<T, String> classNameOf,
            Consumer<T> syncTicker,
            Consumer<T> asyncTicker,
            Predicate<T> isAlive) {
        if (!asyncTickEnabled || queue == null || queue.size() < minAsyncBatch) {
            return false;
        }
        return tickQueue(queue, classNameOf, syncTicker, asyncTicker, isAlive, defaultExecutor());
    }

    /**
     * Ticks one {@code ParticleManager} layer queue under this policy.
     * <p>
     * Returns {@code false} without mutating {@code queue} when async ticking is disabled, when the queue is
     * smaller than {@link #minAsyncBatch}, or when fewer than {@link #minAsyncBatch} entries match the exact
     * class-name allowlist — letting the caller run vanilla's synchronous loop unchanged.
     * <p>
     * When active, sync-required particles run on the calling (client main) thread, async-eligible particles
     * run in bounded chunks on {@code executor} via {@link #executeAsync} and join before returning, and
     * expired particles are pruned from {@code queue} on the calling thread.
     *
     * @return {@code true} if this policy handled the queue, {@code false} if the caller should run vanilla
     *         synchronous ticking unchanged.
     */
    public <T> boolean tickQueue(
            Queue<T> queue,
            Function<T, String> classNameOf,
            Consumer<T> syncTicker,
            Consumer<T> asyncTicker,
            Predicate<T> isAlive,
            Executor executor) {
        if (!asyncTickEnabled || queue == null || queue.size() < minAsyncBatch) {
            return false;
        }
        List<T> snapshot = new ArrayList<>(queue);
        Partition<T> split = partition(snapshot, classNameOf);
        if (split.asyncEligible().isEmpty()) {
            return false;
        }
        List<T> syncRequired = split.syncRequired();
        for (T particle : syncRequired) {
            syncTicker.accept(particle);
        }
        noteSyncTick(syncRequired.size());

        List<T> asyncEligible = split.asyncEligible();
        List<Runnable> tasks = new ArrayList<>(asyncEligible.size());
        for (T particle : asyncEligible) {
            tasks.add(() -> asyncTicker.accept(particle));
        }
        executeAsync(tasks, executor, DEFAULT_ASYNC_CHUNK_SIZE);

        Iterator<T> iterator = queue.iterator();
        while (iterator.hasNext()) {
            if (!isAlive.test(iterator.next())) {
                iterator.remove();
            }
        }
        return true;
    }

    public void noteSyncTick(int count) {
        if (count > 0) {
            syncParticlesTicked.addAndGet(count);
        }
    }

    public long asyncBatchesDispatched() {
        return asyncBatchesDispatched.get();
    }

    public long asyncParticlesTicked() {
        return asyncParticlesTicked.get();
    }

    public long syncParticlesTicked() {
        return syncParticlesTicked.get();
    }

    public long workerFaults() {
        return workerFaults.get();
    }

    public String summary() {
        return "particleTickPolicy asyncEnabled=" + asyncTickEnabled
                + " allowlist=" + allowlist.size()
                + " asyncBatches=" + asyncBatchesDispatched()
                + " asyncTicked=" + asyncParticlesTicked()
                + " syncTicked=" + syncParticlesTicked()
                + " faults=" + workerFaults();
    }
}
