package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-100: {@link VulkanBackendAdapter#facet$lane1DrawLayer} records into the frame's
 * unified command buffer on the premise that a preceding window opened the recording, and
 * nothing at the entry re-opens it. After a swapchain rebuild is consumed at the present tail
 * (a present-mode change applied in-world), the first terrain draw arrived with the buffer
 * EXECUTABLE and the client died at {@code beginPass} - after the acquire barriers and
 * {@code vkCmdBeginRenderPass} had already been recorded natively.
 * <p>
 * The form-1 guard refuses the layer whenever the buffer is not recording, counted by
 * {@code lane1GuardNotRecording}. The adapter is device-bound, so the test allocates it
 * without a constructor (the {@code FlushPendingBeforeGlDrawTest} shape) and installs only
 * the fields the guard family reads: a real {@link VulkanCommandBufferState} driven to the
 * state under test, a non-null command buffer / frame target, and a coordinator whose stage
 * marks need no host.
 * <p>
 * R-141: the pre-terrain flush is the preceding window the guard presumes, so it runs ahead
 * of the guard's state read. In a quiet frame the sky, the void plane and the sun are the
 * only work queued ahead of the terrain; seated behind the guard, their flush never ran once
 * the load window's incidental flush activity stopped covering the entry, and every layer
 * was refused for the rest of the run (measured on the glprobe scene, transitions at frames
 * 187 and 294). The pins below hold both halves of the contract: the flush runs first and
 * drains what is queued, and an empty flush starts no recording (Q5-2), so the guard still
 * refuses - and counts - a frame nothing preceded.
 */
class Lane1DrawLayerRecordingGuardTest {

    private static Unsafe unsafe() throws Exception {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        return (Unsafe) theUnsafe.get(null);
    }

    private static void setField(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static long longField(Object target, Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(target);
    }

    /** An adapter whose guard family sees the given command-buffer state and nothing else live. */
    private static VulkanBackendAdapter backendWithState(VulkanCommandBufferState state) throws Exception {
        Unsafe unsafe = unsafe();
        VulkanBackendAdapter backend =
                (VulkanBackendAdapter) unsafe.allocateInstance(VulkanBackendAdapter.class);
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        setField(backend, VulkanBackendAdapter.class, "frameCoordinator", coordinator);
        setField(coordinator, FrameCoordinator.class, "commandBuffer",
                unsafe.allocateInstance(VkCommandBuffer.class));
        Lane2ImmediateRecorder funnel =
                (Lane2ImmediateRecorder) unsafe.allocateInstance(Lane2ImmediateRecorder.class);
        setField(backend, VulkanBackendAdapter.class, "funnel", funnel);
        // R-141: the entry now runs the pre-terrain flush ahead of the recording guard, so
        // the funnel carries the empty-queue state the flush's early return reads (the
        // FlushPendingBeforeGlDrawTest install set). An empty queue makes the flush a
        // no-op that starts no recording, which is what the refusal pins below rely on.
        setField(funnel, Lane2ImmediateRecorder.class, "targetRegistry", new RenderTargetRegistry());
        setField(funnel, Lane2ImmediateRecorder.class, "immediateStatistics", new ImmediateStatistics());
        setField(funnel, Lane2ImmediateRecorder.class, "fontBatch", new FontBatch());
        setField(funnel, Lane2ImmediateRecorder.class, "immediateGroups",
                new java.util.ArrayList<ImmediateGroup>());
        setField(funnel, Lane2ImmediateRecorder.class, "postAcceptDroppedByFormat",
                new int[VulkanImmediateFormats.COUNT]);
        setField(funnel, Lane2ImmediateRecorder.class, "frame",
                (FrameCoordinator) unsafe.allocateInstance(FrameCoordinator.class));
        setField(funnel, Lane2ImmediateRecorder.class, "frameTarget",
                java.lang.reflect.Proxy.newProxyInstance(
                        Lane1DrawLayerRecordingGuardTest.class.getClassLoader(),
                        new Class<?>[] {FrameImageTarget.class},
                        (proxy, method, args) -> {
                            throw new UnsupportedOperationException(
                                    "the guard family must not call the frame target: " + method.getName());
                        }));
        setField(coordinator, FrameCoordinator.class, "commandState", state);
        return backend;
    }

    private static void drawLayer(VulkanBackendAdapter backend) {
        // A non-zero camera (T-7): an origin input would let a regression
        // that collapses the pose to the origin pass this guard unseen.
        backend.facet$lane1DrawLayer(0, new float[16], new float[16], 100.5, 65.62, -200.25);
    }

    private static Lane2ImmediateRecorder funnelOf(VulkanBackendAdapter backend) throws Exception {
        Field field = VulkanBackendAdapter.class.getDeclaredField("funnel");
        field.setAccessible(true);
        return (Lane2ImmediateRecorder) field.get(backend);
    }

    private static long preflushFrames(VulkanBackendAdapter backend) throws Exception {
        return longField(funnelOf(backend), Lane2ImmediateRecorder.class, "preflushFrames");
    }

    @Test
    void executableBufferIsRefusedAndCounted() throws Exception {
        VulkanCommandBufferState state = new VulkanCommandBufferState(4242L);
        state.begin();
        state.end();
        VulkanBackendAdapter backend = backendWithState(state);

        drawLayer(backend);

        String summary = backend.facet$lane1DiagnosticsSummary();
        assertTrue(summary.contains("guardNotRecording=1"), summary);
        assertTrue(summary.contains("guardCmd=0"), summary);
        assertTrue(summary.contains("guardStall=0"), summary);
        assertTrue(summary.contains("guardTarget=0"), summary);
        assertTrue(summary.contains("guardPass=0"), summary);
        assertTrue(summary.contains("drawCalls=1"), summary);
    }

    @Test
    void initialBufferIsRefusedAndCounted() throws Exception {
        VulkanBackendAdapter backend = backendWithState(new VulkanCommandBufferState(4243L));

        drawLayer(backend);

        assertTrue(backend.facet$lane1DiagnosticsSummary().contains("guardNotRecording=1"),
                backend.facet$lane1DiagnosticsSummary());
    }

    @Test
    void pendingBufferIsRefusedAndCounted() throws Exception {
        VulkanCommandBufferState state = new VulkanCommandBufferState(4244L);
        state.begin();
        state.end();
        state.submitted();
        VulkanBackendAdapter backend = backendWithState(state);

        drawLayer(backend);

        assertTrue(backend.facet$lane1DiagnosticsSummary().contains("guardNotRecording=1"),
                backend.facet$lane1DiagnosticsSummary());
    }

    @Test
    void renderPassStateStillLandsOnThePassGuard() throws Exception {
        VulkanCommandBufferState state = new VulkanCommandBufferState(4245L);
        state.begin();
        state.beginPass(7L);
        VulkanBackendAdapter backend = backendWithState(state);

        drawLayer(backend);

        String summary = backend.facet$lane1DiagnosticsSummary();
        assertTrue(summary.contains("guardPass=1"), summary);
        assertTrue(summary.contains("guardNotRecording=0"), summary);
    }

    @Test
    void emptyPreflushRunsAheadOfTheGuardAndStartsNoRecording() throws Exception {
        // R-141 / Q5-2: the flush runs first, but with nothing queued ahead of the terrain
        // it starts no recording, so the swapchain-rebuild frame R-100 was written for
        // keeps its form-1 outcome - refused and counted, exactly as before the reorder.
        VulkanCommandBufferState state = new VulkanCommandBufferState(4247L);
        state.begin();
        state.end();
        VulkanBackendAdapter backend = backendWithState(state);

        drawLayer(backend);

        assertEquals(1L, preflushFrames(backend),
                "the pre-terrain flush must run ahead of the recording guard");
        assertTrue(backend.facet$lane1DiagnosticsSummary().contains("guardNotRecording=1"),
                backend.facet$lane1DiagnosticsSummary());
    }

    @Test
    void preflushRunsAheadOfTheViewsGuardWhenRecording() throws Exception {
        // R-141 order pin: in the old seat the flush sat behind the views guard, so a
        // views-guard landing never ran it. With the flush ahead of the recording guard,
        // a recording frame that lands on the views guard has already run it.
        VulkanCommandBufferState state = new VulkanCommandBufferState(4248L);
        state.begin();
        VulkanBackendAdapter backend = backendWithState(state);
        setField(backend, VulkanBackendAdapter.class, "lane1",
                unsafe().allocateInstance(
                        org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend.class));
        long frameId = longField(backend.frameCoordinator, FrameCoordinator.class, "frameId");
        setField(backend, VulkanBackendAdapter.class, "lane1PreparedFrame", frameId);

        drawLayer(backend);

        assertEquals(1L, longField(backend, VulkanBackendAdapter.class, "lane1GuardViews"));
        assertEquals(1L, preflushFrames(backend),
                "the pre-terrain flush must run before the guard family decides the layer");
    }

    @Test
    void passGuardStillPrecedesThePreflush() throws Exception {
        // The flush must not run while a render pass is open (its window path would be
        // the wrong arm): the pass guard keeps its seat ahead of it.
        VulkanCommandBufferState state = new VulkanCommandBufferState(4249L);
        state.begin();
        state.beginPass(7L);
        VulkanBackendAdapter backend = backendWithState(state);

        drawLayer(backend);

        assertTrue(backend.facet$lane1DiagnosticsSummary().contains("guardPass=1"),
                backend.facet$lane1DiagnosticsSummary());
        assertEquals(0L, preflushFrames(backend),
                "the pre-terrain flush must not run ahead of the pass guard");
    }

    @Test
    void preflushDrainsQueuedPreTerrainWork() throws Exception {
        // The funnel half of the R-141 contract: work queued ahead of the terrain (the
        // sky, the void plane, the sun) is drained by the pre-terrain flush, not stranded
        // for a later boundary. The replacement-announced route is the flush test's
        // device-free drain: the group is processed and counted, the queue left empty.
        Lane2ImmediateRecorder funnel =
                (Lane2ImmediateRecorder) unsafe().allocateInstance(Lane2ImmediateRecorder.class);
        setField(funnel, Lane2ImmediateRecorder.class, "targetRegistry", new RenderTargetRegistry());
        setField(funnel, Lane2ImmediateRecorder.class, "immediateStatistics", new ImmediateStatistics());
        setField(funnel, Lane2ImmediateRecorder.class, "fontBatch", new FontBatch());
        setField(funnel, Lane2ImmediateRecorder.class, "immediateGroups",
                new java.util.ArrayList<ImmediateGroup>());
        setField(funnel, Lane2ImmediateRecorder.class, "postAcceptDroppedByFormat",
                new int[VulkanImmediateFormats.COUNT]);
        setField(funnel, Lane2ImmediateRecorder.class, "frame",
                (FrameCoordinator) unsafe().allocateInstance(FrameCoordinator.class));
        funnel.targetRegistry.noteReplacementAnnounced();
        ImmediateGroup queued = ImmediateGroup.obtain(
                null, new float[16], new float[16], VulkanImmediateFormats.ITEM, 7, 11L, null, 0L);
        queued.batches = 3;
        funnel.immediateGroups.add(queued);

        funnel.facet$preflushBeforeTerrain();

        assertEquals(1L, longField(funnel, Lane2ImmediateRecorder.class, "preflushFrames"));
        assertTrue(longField(funnel, Lane2ImmediateRecorder.class, "preflushGroupsDrained") >= 1L,
                "the pre-terrain flush must count the queued group it drained");
        assertTrue(funnel.immediateGroups.isEmpty(),
                "queued pre-terrain work must be processed by the flush, not left queued");
        assertEquals(3, funnel.immediateStatistics.postAcceptDroppedGroups());
    }

    @Test
    void recordingBufferPassesTheGuardAndLandsOnTheViewsGuard() throws Exception {
        VulkanCommandBufferState state = new VulkanCommandBufferState(4246L);
        state.begin();
        VulkanBackendAdapter backend = backendWithState(state);
        // Past the guard, the entry prepares the frame and then needs the atlas/lightmap
        // views; with the frontend installed, the frame already prepared and no atlas, the
        // views guard is the landing pad that proves the recording guard let the call through.
        setField(backend, VulkanBackendAdapter.class, "lane1",
                unsafe().allocateInstance(
                        org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend.class));
        long frameId = longField(backend.frameCoordinator, FrameCoordinator.class, "frameId");
        setField(backend, VulkanBackendAdapter.class, "lane1PreparedFrame", frameId);

        drawLayer(backend);

        assertEquals(0L, longField(backend, VulkanBackendAdapter.class, "lane1GuardNotRecording"));
        assertEquals(1L, longField(backend, VulkanBackendAdapter.class, "lane1GuardViews"));
    }
}
