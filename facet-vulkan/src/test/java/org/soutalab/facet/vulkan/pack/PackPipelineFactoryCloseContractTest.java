package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.vulkan.TestInstances;
import org.soutalab.facet.vulkan.VulkanContext;

import java.lang.reflect.Constructor;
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

    private static VulkanContext deviceContext() throws Exception {
        Constructor<VulkanContext> constructor = VulkanContext.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        VulkanContext context = constructor.newInstance();
        Field device = VulkanContext.class.getDeclaredField("device");
        device.setAccessible(true);
        device.set(context, TestInstances.allocate(VkDevice.class));
        return context;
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

    @Test
    void throwingDestroyersStillDestroyTheRestAndRunDrainedCallbacks() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Long> attemptedPipelines = new CopyOnWriteArrayList<>();
        List<Long> attemptedModules = new CopyOnWriteArrayList<>();
        PackPipelineFactory factory = new PackPipelineFactory(null,
                request -> {
                    if (!"late".equals(request.cacheKey())) {
                        return "first".equals(request.cacheKey()) ? 0x1001L : 0x1002L;
                    }
                    entered.countDown();
                    awaitUninterruptibly(release);
                    return 0x1003L;
                },
                words -> words[1] == 1 ? 0x2001L : 0x2002L,
                handle -> {
                    attemptedPipelines.add(handle);
                    if (handle == 0x1001L) {
                        throw new RuntimeException("pipeline destroy failed");
                    }
                },
                handle -> {
                    attemptedModules.add(handle);
                    if (handle == 0x2001L) {
                        throw new AssertionError("module destroy failed");
                    }
                },
                0L);

        assertEquals(0x1001L, factory.graphicsPipeline(request("first")));
        assertEquals(0x1002L, factory.graphicsPipeline(request("second")));
        assertEquals(0x2001L, factory.shaderModule(new int[] {0x07230203, 1}));
        assertEquals(0x2002L, factory.shaderModule(new int[] {0x07230203, 2}));

        assertTrue(factory.prewarmGraphicsPipeline(request("late")));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertFalse(factory.closeAndReportDrained());

        CountDownLatch callbackRan = new CountDownLatch(1);
        factory.whenCreationsDrained(callbackRan::countDown);

        release.countDown();
        assertTrue(callbackRan.await(5, TimeUnit.SECONDS),
                "a throwing destroyer must not skip the drained callbacks");
        assertEquals(3, attemptedPipelines.size(),
                "every retired pipeline must be attempted even after one throws: " + attemptedPipelines);
        assertTrue(attemptedPipelines.containsAll(List.of(0x1001L, 0x1002L, 0x1003L)));
        assertEquals(2, attemptedModules.size(),
                "every retired module must be attempted even after one throws: " + attemptedModules);
        assertTrue(attemptedModules.containsAll(List.of(0x2001L, 0x2002L)));
    }

    @Test
    void deferredDrainIsSerializedWithDeviceTeardown() throws Exception {
        VulkanContext context = deviceContext();
        CountDownLatch compileEntered = new CountDownLatch(1);
        CountDownLatch releaseCompile = new CountDownLatch(1);
        CountDownLatch destroyEntered = new CountDownLatch(1);
        CountDownLatch releaseDestroy = new CountDownLatch(1);
        CountDownLatch callbackRan = new CountDownLatch(1);
        List<String> events = new CopyOnWriteArrayList<>();
        PackPipelineFactory factory = new PackPipelineFactory(context,
                request -> {
                    if ("blocked".equals(request.cacheKey())) {
                        compileEntered.countDown();
                        awaitUninterruptibly(releaseCompile);
                        return LATE_PIPELINE;
                    }
                    return CACHED_PIPELINE;
                },
                words -> MODULE_HANDLE,
                handle -> {
                    events.add("pipeline-destroy-enter:" + handle);
                    destroyEntered.countDown();
                    awaitUninterruptibly(releaseDestroy);
                    events.add("pipeline-destroyed:" + handle);
                },
                handle -> events.add("module-destroyed:" + handle),
                0L);

        assertEquals(CACHED_PIPELINE, factory.graphicsPipeline(request("cached")));
        assertTrue(factory.prewarmGraphicsPipeline(request("blocked")));
        assertTrue(compileEntered.await(5, TimeUnit.SECONDS));
        assertFalse(factory.closeAndReportDrained());
        factory.whenCreationsDrained(callbackRan::countDown);
        releaseCompile.countDown();
        assertTrue(destroyEntered.await(5, TimeUnit.SECONDS),
                "the deferred drain must reach the pipeline destroyer");

        CountDownLatch teardownStarted = new CountDownLatch(1);
        CountDownLatch deviceDestroyed = new CountDownLatch(1);
        Thread deviceTeardown = new Thread(() -> {
            teardownStarted.countDown();
            assertTrue(context.facet$destroyDevice(device -> {
                events.add("device-destroyed");
                deviceDestroyed.countDown();
            }));
        }, "pack-device-teardown-test");
        deviceTeardown.start();
        assertTrue(teardownStarted.await(5, TimeUnit.SECONDS));
        assertFalse(deviceDestroyed.await(100, TimeUnit.MILLISECONDS),
                "device teardown must wait for an in-flight deferred destroyer");

        releaseDestroy.countDown();
        deviceTeardown.join(5_000L);
        assertFalse(deviceTeardown.isAlive());
        assertTrue(callbackRan.await(5, TimeUnit.SECONDS));
        int destroyedIndex = events.indexOf("pipeline-destroyed:" + CACHED_PIPELINE);
        int deviceIndex = events.indexOf("device-destroyed");
        assertTrue(destroyedIndex >= 0, "the deferred drain must destroy the cached pipeline: " + events);
        assertTrue(deviceIndex > destroyedIndex,
                "the deferred drain must complete before device destruction: " + events);
    }

    @Test
    void deviceTeardownWaitsForBlockedPrewarmCreationBeforeDestroying() throws Exception {
        VulkanContext context = deviceContext();
        CountDownLatch compileEntered = new CountDownLatch(1);
        CountDownLatch releaseCompile = new CountDownLatch(1);
        List<Long> destroyed = new CopyOnWriteArrayList<>();
        List<String> events = new CopyOnWriteArrayList<>();
        PackPipelineFactory factory = new PackPipelineFactory(context,
                request -> {
                    if ("blocked".equals(request.cacheKey())) {
                        compileEntered.countDown();
                        awaitUninterruptibly(releaseCompile);
                        return LATE_PIPELINE;
                    }
                    return CACHED_PIPELINE;
                },
                words -> MODULE_HANDLE,
                handle -> {
                    destroyed.add(handle);
                    events.add("pipeline-destroyed:" + handle);
                },
                words -> { },
                0L);

        assertEquals(CACHED_PIPELINE, factory.graphicsPipeline(request("cached")));
        assertTrue(factory.prewarmGraphicsPipeline(request("blocked")));
        assertTrue(compileEntered.await(5, TimeUnit.SECONDS));
        assertFalse(factory.closeAndReportDrained());
        CountDownLatch drained = new CountDownLatch(1);
        factory.whenCreationsDrained(() -> {
            boolean ran = context.facet$runWhileDeviceLive(() -> events.add("descriptors-closed"));
            events.add(ran ? "descriptors-live" : "descriptors-skipped");
            drained.countDown();
        });

        CountDownLatch teardownStarted = new CountDownLatch(1);
        CountDownLatch deviceDestroyed = new CountDownLatch(1);
        Thread deviceTeardown = new Thread(() -> {
            teardownStarted.countDown();
            assertTrue(context.facet$destroyDevice(device -> {
                events.add("device-destroyed");
                deviceDestroyed.countDown();
            }));
        }, "pack-device-teardown-test");
        deviceTeardown.start();
        assertTrue(teardownStarted.await(5, TimeUnit.SECONDS));
        assertFalse(deviceDestroyed.await(100, TimeUnit.MILLISECONDS),
                "device teardown must wait for the blocked prewarm creation before vkDestroyDevice");
        assertTrue(destroyed.isEmpty(),
                "device teardown must not proceed while a prewarm creation is active: " + destroyed);
        assertTrue(events.isEmpty(),
                "no deferred teardown may run while a prewarm creation is active: " + events);

        long refusalDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean refused = false;
        while (System.nanoTime() < refusalDeadline) {
            if (!context.facet$acquireDeviceUse()) {
                refused = true;
                break;
            }
            context.facet$releaseDeviceUse();
            Thread.onSpinWait();
        }
        assertTrue(refused,
                "teardown must refuse new device-use leases while waiting for the active creation");

        releaseCompile.countDown();
        deviceTeardown.join(5_000L);
        assertFalse(deviceTeardown.isAlive());
        assertTrue(deviceDestroyed.await(5, TimeUnit.SECONDS));
        assertTrue(drained.await(5, TimeUnit.SECONDS));
        assertEquals(2, destroyed.size(),
                "cached and late handles must be retired before device destruction: " + destroyed);
        assertTrue(destroyed.contains(CACHED_PIPELINE));
        assertTrue(destroyed.contains(LATE_PIPELINE));
        assertFalse(factory.isGraphicsPipelineCached("blocked"),
                "a handle created after close must not be inserted into the cache");
        int cachedIndex = events.indexOf("pipeline-destroyed:" + CACHED_PIPELINE);
        int lateIndex = events.indexOf("pipeline-destroyed:" + LATE_PIPELINE);
        int descriptorsIndex = events.indexOf("descriptors-live");
        int deviceIndex = events.indexOf("device-destroyed");
        assertTrue(cachedIndex >= 0 && lateIndex >= 0 && descriptorsIndex >= 0 && deviceIndex >= 0,
                "retired handles and deferred descriptors must run while the device is live: " + events);
        assertTrue(cachedIndex < deviceIndex && lateIndex < deviceIndex,
                "retired handles must be destroyed before device destruction: " + events);
        assertTrue(events.contains("descriptors-closed"), "deferred descriptors must close: " + events);
        assertTrue(descriptorsIndex < deviceIndex,
                "descriptor layouts must drain before device destruction: " + events);
        assertFalse(context.facet$runWhileDeviceLive(() -> events.add("late-device-use")),
                "late device work must be refused once teardown has completed");
    }

    @Test
    void registeredTeardownDrainsRunBeforeDeviceDestructionAndGuardRejectsLateWork() throws Exception {
        VulkanContext context = deviceContext();
        List<String> events = new CopyOnWriteArrayList<>();
        context.facet$registerDeviceTeardownDrain(() -> events.add("factory-drain"));
        assertTrue(context.facet$destroyDevice(device -> events.add("device-destroyed")));
        assertFalse(context.facet$runWhileDeviceLive(() -> events.add("late-device-use")));
        assertFalse(context.facet$acquireDeviceUse(),
                "a device-use lease must be refused once the device is gone");
        assertEquals(List.of("factory-drain", "device-destroyed"), events);
    }
}
