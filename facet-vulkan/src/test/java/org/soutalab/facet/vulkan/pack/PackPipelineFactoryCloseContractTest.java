package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DepthCompareOp;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;

/**
 * Lifetime contract for {@link PackPipelineFactory}'s prewarm pool close:
 * close must never destroy cached pipelines/modules while a prewarm worker is
 * still inside a creation that may reference them, a handle created after
 * close began must be retired (not cached, not leaked), creationLocks entries
 * must be removed on completion and close, and the normal cache-hit path must
 * stay unchanged. Device-free: the package-private compile/destroy seams stand
 * in for the driver and the blocked compiler awaits uninterruptibly, matching a
 * native vkCreateGraphicsPipelines call that ignores shutdownNow.
 */
class PackPipelineFactoryCloseContractTest {

    private static final long CACHED_PIPELINE = 0x1001L;
    private static final long LATE_PIPELINE = 0x1002L;
    private static final long MODULE_HANDLE = 0x2001L;

    private static PackPipelineFactory.GraphicsRequest request(String cacheKey) {
        return new PackPipelineFactory.GraphicsRequest(
                cacheKey, new int[] {0x07230203}, null, null, 0x10L,
                List.of(), 0, null,
                false, false, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                DepthCompareOp.DEFAULT);
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException ignored) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static int creationLockCount(PackPipelineFactory factory) {
        try {
            Field field = PackPipelineFactory.class.getDeclaredField("creationLocks");
            field.setAccessible(true);
            return ((Map<?, ?>) field.get(factory)).size();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    @Test
    void normalCreationAndHitPathsStayUnchangedAndLockEntriesAreRemoved() {
        AtomicInteger pipelineCompiles = new AtomicInteger();
        AtomicInteger moduleCompiles = new AtomicInteger();
        List<Long> destroyedPipelines = new CopyOnWriteArrayList<>();
        List<Long> destroyedModules = new CopyOnWriteArrayList<>();
        PackPipelineFactory factory = new PackPipelineFactory(null,
                request -> {
                    pipelineCompiles.incrementAndGet();
                    return CACHED_PIPELINE;
                },
                words -> {
                    moduleCompiles.incrementAndGet();
                    return MODULE_HANDLE;
                },
                destroyedPipelines::add,
                destroyedModules::add,
                1_000L);

        PackPipelineFactory.GraphicsRequest cached = request("normal");
        assertEquals(CACHED_PIPELINE, factory.graphicsPipeline(cached));
        assertEquals(CACHED_PIPELINE, factory.graphicsPipeline(cached));
        assertEquals(1, pipelineCompiles.get());
        assertTrue(factory.isGraphicsPipelineCached("normal"));
        assertFalse(factory.prewarmGraphicsPipeline(cached));
        assertEquals(1, pipelineCompiles.get());

        int[] words = {0x07230203, 1, 2, 3};
        assertEquals(MODULE_HANDLE, factory.shaderModule(words));
        assertEquals(MODULE_HANDLE, factory.shaderModule(words));
        assertEquals(1, moduleCompiles.get());
        assertEquals(0, creationLockCount(factory), "creation lock must be removed after creation completes");

        assertTrue(factory.closeAndReportDrained());
        assertFalse(factory.isGraphicsPipelineCached("normal"));
        assertEquals(List.of(CACHED_PIPELINE), destroyedPipelines);
        assertEquals(List.of(MODULE_HANDLE), destroyedModules);
        assertEquals(0, creationLockCount(factory), "close must clear any creation lock entries");
    }

    @Test
    void closeRetiresCachedAndLateHandlesOnlyAfterBlockedPrewarmReturns() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger pipelineCompiles = new AtomicInteger();
        List<Long> destroyedPipelines = new CopyOnWriteArrayList<>();
        List<Long> destroyedModules = new CopyOnWriteArrayList<>();
        PackPipelineFactory factory = new PackPipelineFactory(null,
                request -> {
                    pipelineCompiles.incrementAndGet();
                    if (!"late".equals(request.cacheKey())) {
                        return CACHED_PIPELINE;
                    }
                    entered.countDown();
                    awaitUninterruptibly(release);
                    return LATE_PIPELINE;
                },
                words -> MODULE_HANDLE,
                destroyedPipelines::add,
                destroyedModules::add,
                0L);

        // One cached handle exists before close, so the test observes whether
        // close destroys it while the prewarm compile is still inside the driver.
        assertEquals(CACHED_PIPELINE, factory.graphicsPipeline(request("cached")));
        assertTrue(factory.prewarmGraphicsPipeline(request("late")));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertEquals(2, pipelineCompiles.get());

        assertFalse(factory.closeAndReportDrained());
        assertTrue(destroyedPipelines.isEmpty(),
                "close must not destroy cached pipelines while a prewarm creation is active");
        assertTrue(destroyedModules.isEmpty());

        CountDownLatch drained = new CountDownLatch(1);
        AtomicInteger destroyedAtDrainCallback = new AtomicInteger(-1);
        factory.whenCreationsDrained(() -> {
            destroyedAtDrainCallback.set(destroyedPipelines.size());
            drained.countDown();
        });

        release.countDown();
        assertTrue(drained.await(5, TimeUnit.SECONDS));
        assertEquals(2, destroyedAtDrainCallback.get(),
                "deferred teardown callback must run after every retired handle is destroyed");
        assertEquals(2, destroyedPipelines.size());
        assertTrue(destroyedPipelines.contains(CACHED_PIPELINE));
        assertTrue(destroyedPipelines.contains(LATE_PIPELINE));
        assertFalse(factory.isGraphicsPipelineCached("late"),
                "a handle created after close must not be inserted into the cache");
        assertEquals(0, creationLockCount(factory), "creation lock must be removed on completion");
        assertThrows(IllegalStateException.class, () -> factory.graphicsPipeline(request("after-close")));
        assertFalse(factory.prewarmGraphicsPipeline(request("after-close")));
    }

    @Test
    void blockedShaderModuleCreationIsRetiredOnceAndNeverCached() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Long> destroyedModules = new CopyOnWriteArrayList<>();
        PackPipelineFactory factory = new PackPipelineFactory(null,
                request -> CACHED_PIPELINE,
                words -> {
                    entered.countDown();
                    awaitUninterruptibly(release);
                    return MODULE_HANDLE;
                },
                handle -> { },
                destroyedModules::add,
                0L);

        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread creator = new Thread(() -> {
            try {
                factory.shaderModule(new int[] {0x07230203, 7});
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        }, "pack-module-close-test");
        creator.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        assertFalse(factory.closeAndReportDrained());
        assertTrue(destroyedModules.isEmpty(),
                "close must not destroy modules while a module creation is active");

        release.countDown();
        creator.join(5_000L);
        assertFalse(creator.isAlive());
        assertInstanceOf(IllegalStateException.class, failure.get());
        assertEquals(List.of(MODULE_HANDLE), destroyedModules,
                "late module must be destroyed exactly once");
        assertEquals(0, creationLockCount(factory));
        assertThrows(IllegalStateException.class,
                () -> factory.shaderModule(new int[] {0x07230203, 7}));
    }
}
