package org.soutalab.facet.impl.render.particle;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for #429 section 12: thread-safety boundary of async particle ticking and per-tick
 * concurrent particle light caching.
 */
class FacetParticleAsyncTest {

    static class SafeBaseParticle {
    }

    static class ModSubclassParticle extends SafeBaseParticle {
    }

    @Test
    void defaultPolicyIsSynchronousAndExactClassAllowlistRejectsSubclasses() {
        FacetParticleTickPolicy defaultPolicy = new FacetParticleTickPolicy();
        assertFalse(defaultPolicy.asyncTickEnabled(), "default must stay synchronous for mod safety");
        assertTrue(defaultPolicy.isAsyncEligibleClassName("net.minecraft.client.particle.ParticleSmokeNormal"));
        assertFalse(defaultPolicy.isAsyncEligibleClassName("net.minecraft.client.particle.ParticleLava"),
                "particles that spawn children must stay excluded");

        FacetParticleTickPolicy custom = new FacetParticleTickPolicy(
                true, Set.of(SafeBaseParticle.class.getName()), 2);
        assertTrue(custom.isAsyncEligibleClass(SafeBaseParticle.class));
        assertFalse(custom.isAsyncEligibleClass(ModSubclassParticle.class),
                "mod subclasses of an allowlisted class must never inherit async eligibility");
        assertFalse(custom.isAsyncEligibleClass(null));
    }

    @Test
    void partitionRespectsEnableFlagThresholdAndModSafetyBoundary() {
        FacetParticleTickPolicy policy = new FacetParticleTickPolicy(
                false, Set.of("safe.A"), 3);
        List<String> classes = List.of("safe.A", "safe.A", "safe.A", "mod.Custom");

        FacetParticleTickPolicy.Partition<String> disabled = policy.partition(classes, s -> s);
        assertTrue(disabled.asyncEligible().isEmpty());
        assertEquals(4, disabled.syncRequired().size());

        policy.setAsyncTickEnabled(true);
        FacetParticleTickPolicy.Partition<String> belowThreshold =
                policy.partition(List.of("safe.A", "safe.A", "mod.Custom"), s -> s);
        assertTrue(belowThreshold.asyncEligible().isEmpty(), "batches smaller than threshold stay sync");
        assertEquals(3, belowThreshold.syncRequired().size());

        FacetParticleTickPolicy.Partition<String> aboveThreshold = policy.partition(classes, s -> s);
        assertEquals(3, aboveThreshold.asyncEligible().size());
        assertEquals(List.of("mod.Custom"), aboveThreshold.syncRequired());
    }

    @Test
    void executeAsyncRunsAllTasksAndCountsWorkerFaultsWithoutDroppingWork() {
        FacetParticleTickPolicy policy = new FacetParticleTickPolicy(true, Set.of("safe.A"), 1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AtomicInteger completed = new AtomicInteger();
            List<Runnable> tasks = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                final int idx = i;
                tasks.add(() -> {
                    if (idx == 7) {
                        throw new IllegalStateException("simulated particle fault");
                    }
                    completed.incrementAndGet();
                });
            }
            policy.executeAsync(tasks, pool, 4);
            assertEquals(19, completed.get());
            assertEquals(19, policy.asyncParticlesTicked());
            assertEquals(1, policy.workerFaults());
            assertEquals(5, policy.asyncBatchesDispatched());
        } finally {
            pool.shutdownNow();
        }
    }

    static final class FakeParticle {
        final String className;
        int ticks;
        boolean alive = true;
        Thread tickedOn;

        FakeParticle(String className) {
            this.className = className;
        }
    }

    @Test
    void tickQueueDefaultsToVanillaSyncWithoutDispatchingOrMutatingQueue() {
        FacetParticleTickPolicy policy = new FacetParticleTickPolicy();
        Queue<FakeParticle> queue = new ArrayDeque<>();
        for (int i = 0; i < FacetParticleTickPolicy.MIN_ASYNC_BATCH + 10; i++) {
            queue.add(new FakeParticle("net.minecraft.client.particle.ParticleSmokeNormal"));
        }
        AtomicInteger syncCalls = new AtomicInteger();
        AtomicInteger asyncCalls = new AtomicInteger();

        boolean handled = policy.tickQueue(
                queue,
                p -> p.className,
                p -> syncCalls.incrementAndGet(),
                p -> asyncCalls.incrementAndGet(),
                p -> p.alive,
                Runnable::run);

        assertFalse(handled, "flag OFF must leave vanilla synchronous loop untouched");
        assertEquals(0, syncCalls.get());
        assertEquals(0, asyncCalls.get());
        assertEquals(0, policy.asyncBatchesDispatched());
        assertEquals(FacetParticleTickPolicy.MIN_ASYNC_BATCH + 10, queue.size());
    }

    @Test
    void tickQueueFallsBackToVanillaSyncWhenAllowlistedCountIsBelowThreshold() {
        FacetParticleTickPolicy policy = new FacetParticleTickPolicy();
        policy.setAsyncTickEnabled(true);
        Queue<FakeParticle> queue = new ArrayDeque<>();
        // 63 allowlisted + 20 mod particles => total >= 64, but eligible < 64.
        for (int i = 0; i < FacetParticleTickPolicy.MIN_ASYNC_BATCH - 1; i++) {
            queue.add(new FakeParticle("net.minecraft.client.particle.ParticleFlame"));
        }
        for (int i = 0; i < 20; i++) {
            queue.add(new FakeParticle("com.example.mod.CustomFlameParticle"));
        }
        AtomicInteger syncCalls = new AtomicInteger();
        AtomicInteger asyncCalls = new AtomicInteger();

        boolean handled = policy.tickQueue(
                queue,
                p -> p.className,
                p -> syncCalls.incrementAndGet(),
                p -> asyncCalls.incrementAndGet(),
                p -> p.alive,
                Runnable::run);

        assertFalse(handled, "fewer than MIN_ASYNC_BATCH allowlisted particles must stay on vanilla sync loop");
        assertEquals(0, syncCalls.get());
        assertEquals(0, asyncCalls.get());
        assertEquals(0, policy.asyncBatchesDispatched());
    }

    @Test
    void tickQueuePartitionsDispatchesAsyncAndPrunesExpiredOnMainThread() {
        FacetParticleTickPolicy policy = new FacetParticleTickPolicy();
        policy.setAsyncTickEnabled(true);
        Queue<FakeParticle> queue = new ArrayDeque<>();
        List<FakeParticle> allowlisted = new ArrayList<>();
        List<FakeParticle> modParticles = new ArrayList<>();
        for (int i = 0; i < FacetParticleTickPolicy.MIN_ASYNC_BATCH + 6; i++) {
            FakeParticle p = new FakeParticle("net.minecraft.client.particle.ParticleSmokeNormal");
            allowlisted.add(p);
            queue.add(p);
        }
        for (int i = 0; i < 5; i++) {
            FakeParticle p = new FakeParticle("com.example.mod.CustomParticle");
            modParticles.add(p);
            queue.add(p);
        }

        Thread mainThread = Thread.currentThread();
        ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "test-particle-worker");
            t.setDaemon(true);
            return t;
        });
        try {
            boolean handled = policy.tickQueue(
                    queue,
                    p -> p.className,
                    p -> {
                        p.ticks++;
                        p.tickedOn = Thread.currentThread();
                        if (p == modParticles.get(0)) {
                            p.alive = false;
                        }
                    },
                    p -> {
                        p.ticks++;
                        p.tickedOn = Thread.currentThread();
                        if (p == allowlisted.get(0) || p == allowlisted.get(1)) {
                            p.alive = false;
                        }
                    },
                    p -> p.alive,
                    pool);

            assertTrue(handled);
            for (FakeParticle p : modParticles) {
                assertEquals(1, p.ticks);
                assertEquals(mainThread, p.tickedOn, "mod particles must tick on the calling main thread");
            }
            for (FakeParticle p : allowlisted) {
                assertEquals(1, p.ticks);
                assertTrue(p.tickedOn != mainThread, "allowlisted particles must tick on worker threads");
            }
            assertEquals(5, policy.syncParticlesTicked());
            assertEquals(FacetParticleTickPolicy.MIN_ASYNC_BATCH + 6, policy.asyncParticlesTicked());
            assertTrue(policy.asyncBatchesDispatched() >= 2);
            assertEquals(0, policy.workerFaults());
            assertEquals(FacetParticleTickPolicy.MIN_ASYNC_BATCH + 6 + 5 - 3, queue.size(),
                    "expired particles from both sync and async buckets must be pruned");
            assertFalse(queue.contains(modParticles.get(0)));
            assertFalse(queue.contains(allowlisted.get(0)));
            assertFalse(queue.contains(allowlisted.get(1)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lightCacheHitsWithinTickInvalidatesOnAdvanceAndHandlesConcurrency() throws Exception {
        FacetParticleLightCache cache = new FacetParticleLightCache(128);
        AtomicInteger lookups = new AtomicInteger();

        int first = cache.getOrCompute(10, 64, -20, () -> {
            lookups.incrementAndGet();
            return 0x00F000A0;
        });
        int second = cache.getOrCompute(10, 64, -20, () -> {
            lookups.incrementAndGet();
            return 0x00000000;
        });
        assertEquals(0x00F000A0, first);
        assertEquals(0x00F000A0, second);
        assertEquals(1, lookups.get());
        assertEquals(1, cache.hits());
        assertEquals(1, cache.misses());

        cache.advanceTick();
        assertEquals(0, cache.size());
        assertEquals(1, cache.tickGeneration());

        // Concurrent readers & writers across 4 threads.
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(4);
        AtomicInteger mismatch = new AtomicInteger();
        try {
            for (int t = 0; t < 4; t++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < 64; i++) {
                            int expected = (i * 17) & 0xFFFF;
                            int actual = cache.getOrCompute(i, 64, i, () -> expected);
                            if (actual != expected) {
                                mismatch.incrementAndGet();
                            }
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(0, mismatch.get());
            assertEquals(64, cache.size());
        } finally {
            pool.shutdownNow();
        }
    }
}
