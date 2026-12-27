/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.lod.PackLodDriver;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.TestInstances;
import org.soutalab.facet.vulkan.VulkanContext;
import org.soutalab.facet.vulkan.VulkanRetireQueue;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainDrawStage;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6880: the Stage 1 pipelined recording route must run the same per-frame executor
 * setup as the synchronous route. Both routes call
 * {@code ShaderPackRuntime.configureExecutorForFrame()}, which charges the activated pack's
 * frame attempt / fault injection and installs the active pack identity and Lane 4 LOD
 * driver into the executor before shadow-reuse prediction or the worker submit. Without it,
 * the fresh executor kept a null identity (recording shadow reuse with a null pack and
 * missing every reuse prediction) and a null LOD driver (never composing Lane 4 Tier 1).
 *
 * <p>The device-free helper and the pipelined fault-injection path execute here; the
 * executor's recording body needs a live Vulkan device, so the call placement in both routes
 * is pinned structurally following the house contract-test style.
 */
class PackPipelinedFrameSetupContractTest {

    private static final String RUNTIME =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/ShaderPackRuntime.java";

    @TempDir
    Path shaderpacksRoot;

    private static final class StubLodDriver implements PackLodDriver {
        @Override
        public boolean isLodActive() {
            return false;
        }

        @Override
        public void prepareMainView(CameraPose cam, FrustumPlanes frustum,
                                    int renderDistanceChunks, long frameId) {
        }

        @Override
        public void recordPackComposePass(
                VulkanCommandStream cmd, int frameSlot, ActiveRenderTargets targets,
                long colorTargetView, int colorTargetFormat,
                long depthtex1View, long depthtex1Sampler, int width, int height,
                float[] modelView, float[] projection,
                float sunDirX, float sunDirY, float sunDirZ,
                float fogR, float fogG, float fogB, float fogStart, float fogEnd) {
        }

        @Override
        public String diagnosticsSummary() {
            return "stub-lod";
        }
    }

    private static FacetBackend backendReturning(PackLodDriver driver) {
        return new FacetBackend() {
            @Override
            public String getName() {
                return "setup-test";
            }

            @Override
            public void updateTimings() {
            }

            @Override
            public String getTransferQueueDebugString() {
                return "";
            }

            @Override
            public void delete() {
            }

            @Override
            public PackLodDriver facet$lane4PackDriver() {
                return driver;
            }
        };
    }

    private static final class RecordingSink implements PackFrameSink {
        final List<String> events = new ArrayList<>();

        @Override
        public boolean beginPackRecording(long frameId) {
            events.add("begin:" + frameId);
            return true;
        }

        @Override
        public void endPackRecording() {
            events.add("end");
        }

        @Override
        public void settleCapture(long frameId, boolean packSucceeded) {
            events.add("settle:" + frameId + ":" + packSucceeded);
        }

        @Override
        public boolean promote(long frameId) {
            events.add("promote:" + frameId);
            return true;
        }

        @Override
        public void closePackWindow() {
        }
    }

    private static void setField(Class<?> owner, Object target, String name, Object value)
            throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object field(Class<?> owner, Object target, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static long longField(Class<?> owner, Object target, String name) throws Exception {
        return ((Long) field(owner, target, name)).longValue();
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct).replace("\r\n", "\n");
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        return Files.readString(fromModule).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void bothRecordingRoutesCallTheSharedExecutorSetup() throws IOException {
        String runtime = read(RUNTIME);
        String configure = methodBody(runtime, "void configureExecutorForFrame(");
        int attempt = configure.indexOf("frameAttempts++");
        int fault = configure.indexOf("faultInjectAt > 0 && frameAttempts == faultInjectAt");
        int identity = configure.indexOf("executor.notePackIdentity(activePackName)");
        int lod = configure.indexOf("executor.setLodDriver(");
        assertTrue(attempt >= 0, "the setup charges the frame attempt");
        assertTrue(fault > attempt, "fault injection follows the attempt charge");
        assertTrue(identity > fault, "pack identity is installed after the fault check");
        assertTrue(lod > identity, "the LOD driver is installed beside the identity");
        assertTrue(configure.contains("facet$lane4PackDriver()"),
                "the active backend's Lane 4 driver is resolved into the executor");

        String sync = methodBody(runtime, "private boolean recordFrame(");
        assertTrue(sync.contains("configureExecutorForFrame();"),
                "the synchronous route calls the shared setup");
        assertFalse(sync.contains("notePackIdentity"),
                "the synchronous route does not duplicate identity setup");
        assertFalse(sync.contains("setLodDriver"),
                "the synchronous route does not duplicate LOD setup");
        assertFalse(sync.contains("frameAttempts++"),
                "the synchronous route does not charge attempts itself");

        String pipelined = methodBody(runtime, "private Boolean tryPipelinedFinish(");
        int begin = pipelined.indexOf("sink.beginPackRecording(frameId)");
        int setup = pipelined.indexOf("configureExecutorForFrame();");
        int willReuse = pipelined.indexOf("willReuseShadowThisFrame()");
        int submit = pipelined.indexOf("ensurePackWorker(context).submit(packet)");
        assertTrue(begin >= 0 && setup > begin,
                "pipelined setup runs once the sink grants recording");
        assertTrue(willReuse > setup,
                "setup precedes this frame's shadow-reuse prediction");
        assertTrue(submit > willReuse && submit > setup,
                "setup precedes the Stage 1 worker submit");
        assertTrue(pipelined.contains("frameAttempts--"),
                "the synchronous fallback returns the attempt charge so a frame is charged once");

        assertEquals(2, occurrences(runtime, "configureExecutorForFrame();"),
                "only the two recording routes call the shared setup");
    }

    @Test
    void sharedSetupInstallsIdentityAndLodDriverAndChargesTheAttempt() throws Exception {
        ShaderPackRuntime runtime = TestInstances.allocate(ShaderPackRuntime.class);
        PackFrameExecutor executor = TestInstances.allocate(PackFrameExecutor.class);
        setField(PackFrameExecutor.class, executor, "shadowReuse",
                new ShadowMapReuseController(true));
        setField(PackFrameExecutor.class, executor, "pipelines",
                TestInstances.allocate(PackPipelineFactory.class));
        setField(PackFrameExecutor.class, executor, "attachments",
                TestInstances.allocate(PackAttachments.class));
        setField(ShaderPackRuntime.class, runtime, "executor", executor);
        setField(ShaderPackRuntime.class, runtime, "activePackName", "BSL_v10.1.8.zip");
        setField(ShaderPackRuntime.class, runtime, "frameAttempts", 0L);
        setField(ShaderPackRuntime.class, runtime, "faultInjectAt", 0);

        PackLodDriver driverOne = new StubLodDriver();
        PackLodDriver driverTwo = new StubLodDriver();
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(backendReturning(driverOne));
            runtime.configureExecutorForFrame();
            assertEquals(1L, longField(ShaderPackRuntime.class, runtime, "frameAttempts"));
            assertEquals("BSL_v10.1.8.zip",
                    field(PackFrameExecutor.class, executor, "activePackIdentity"));
            assertSame(driverOne, field(PackFrameExecutor.class, executor, "lodDriver"));

            // The driver and identity follow the current backend/activation on each frame.
            FacetBackends.install(backendReturning(driverTwo));
            runtime.configureExecutorForFrame();
            assertEquals(2L, longField(ShaderPackRuntime.class, runtime, "frameAttempts"));
            assertSame(driverTwo, field(PackFrameExecutor.class, executor, "lodDriver"));

            FacetBackends.install(null);
            runtime.configureExecutorForFrame();
            assertEquals(3L, longField(ShaderPackRuntime.class, runtime, "frameAttempts"));
            assertNull(field(PackFrameExecutor.class, executor, "lodDriver"),
                    "no active backend clears the LOD driver");
        } finally {
            FacetBackends.install(previous);
        }
    }

    @Test
    void faultInjectionFiresAfterChargingAndBeforeAnyExecutorStateWrite() throws Exception {
        ShaderPackRuntime runtime = TestInstances.allocate(ShaderPackRuntime.class);
        PackFrameExecutor executor = TestInstances.allocate(PackFrameExecutor.class);
        setField(ShaderPackRuntime.class, runtime, "executor", executor);
        setField(ShaderPackRuntime.class, runtime, "activePackName", "fault-pack");
        setField(ShaderPackRuntime.class, runtime, "frameAttempts", 1L);
        setField(ShaderPackRuntime.class, runtime, "faultInjectAt", 2);

        // The executor has no shadowReuse/pipelines/attachments wired: an identity write
        // before the injection check would throw NPE instead of the injected fault.
        IllegalStateException fault = assertThrows(IllegalStateException.class,
                runtime::configureExecutorForFrame);
        assertTrue(fault.getMessage().contains("injected pack frame fault"),
                fault.getMessage());
        assertTrue(fault.getMessage().contains("packFaultInject=2"), fault.getMessage());
        assertEquals(2L, longField(ShaderPackRuntime.class, runtime, "frameAttempts"));
        assertNull(field(PackFrameExecutor.class, executor, "activePackIdentity"));
        assertNull(field(PackFrameExecutor.class, executor, "lodDriver"));
    }

    @Test
    void pipelinedRouteRunsSharedSetupAndSettlesInjectedFaultWithoutSubmitting() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = runtime.activationMachine();
        machine.activated("test-pack", 0L);
        long device = 0xFA5E_6880L;
        PackFrameExecutor executor = TestInstances.allocate(PackFrameExecutor.class);
        setField(PackFrameExecutor.class, executor, "terrainDriver",
                TestInstances.allocate(TerrainDrawStage.class));
        setField(ShaderPackRuntime.class, runtime, "executor", executor);
        setField(ShaderPackRuntime.class, runtime, "executorDevice", device);
        setField(ShaderPackRuntime.class, runtime, "activePackName", "test-pack");
        setField(ShaderPackRuntime.class, runtime, "frameAttempts", 0L);
        setField(ShaderPackRuntime.class, runtime, "faultInjectAt", 1);
        RecordingSink sink = new RecordingSink();
        Lane2CaptureSession session = new Lane2CaptureSession(6L);
        try {
            assertEquals(Boolean.FALSE,
                    invokeTryPipelinedFinish(runtime, sink, session, 6L, 0));
            assertEquals(List.of("begin:6", "end", "settle:6:false"), sink.events,
                    "the failed attempt ends recording and settles the capture as failed");
            assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
            assertEquals(1, machine.frameFailures());
            assertEquals(1L, longField(ShaderPackRuntime.class, runtime, "frameAttempts"),
                    "the fault-injected frame is charged exactly once");
            assertNull(runtime.executor(), "the fault retires the executor like the sync route");
            assertNull(field(ShaderPackRuntime.class, runtime, "packWorker"),
                    "the fault fires before any Stage 1 worker is created");
        } finally {
            runtime.deactivate();
            VulkanRetireQueue.dropFor(device);
        }
    }

    @Test
    void syncRouteStillFaultsThroughTheSharedSetup() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = runtime.activationMachine();
        machine.activated("test-pack", 0L);
        long device = 0xFA5E_6881L;
        setField(ShaderPackRuntime.class, runtime, "executor",
                TestInstances.allocate(PackFrameExecutor.class));
        setField(ShaderPackRuntime.class, runtime, "executorDevice", device);
        setField(ShaderPackRuntime.class, runtime, "activePackName", "test-pack");
        setField(ShaderPackRuntime.class, runtime, "frameAttempts", 0L);
        setField(ShaderPackRuntime.class, runtime, "faultInjectAt", 1);
        try {
            boolean recorded = runtime.onFrame(null, null, null, null,
                    context -> {
                        throw new AssertionError("the executor already exists");
                    }, 7L, 0);
            assertFalse(recorded);
            assertEquals(1L, longField(ShaderPackRuntime.class, runtime, "frameAttempts"));
            assertEquals(1, machine.frameFailures());
            assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
            assertNull(runtime.executor());
        } finally {
            runtime.deactivate();
            VulkanRetireQueue.dropFor(device);
        }
    }

    private static Boolean invokeTryPipelinedFinish(ShaderPackRuntime runtime,
                                                    PackFrameSink sink,
                                                    Lane2CaptureSession session,
                                                    long frameId, int frameSlot)
            throws Exception {
        Method method = ShaderPackRuntime.class.getDeclaredMethod("tryPipelinedFinish",
                VulkanContext.class, VkCommandBuffer.class, FrameContext.class,
                PackFrameEnvironment.class, Function.class, PackFrameSink.class,
                Lane2CaptureSession.class, long.class, int.class);
        method.setAccessible(true);
        Function<Object, Object> factory = context -> null;
        return (Boolean) method.invoke(runtime, null, null,
                new FrameContext(frameId, 0, 0.0f), null, factory, sink, session,
                frameId, frameSlot);
    }
}
