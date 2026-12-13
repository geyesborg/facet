package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A deferred main depth clear belongs in front of the first main group queued after it, whichever path queues
 * that group.
 * <p>
 * The accept path's close added its groups without taking the clear, so the clear waited for the next group
 * queued by {@link Lane2ImmediateRecorder#facet$queueImmediateGroup}. With the HUD cache on, JourneyMap's
 * minimap and an open inventory, that was the player model: the 0.0 clear landed in front of it, the minimap
 * escaped its circle, and the player model, slot items and labels failed the depth test.
 * <p>
 * These tests drive the production deferral, accept-path close and queue entry on a device-free recorder. The
 * in-pass recording of {@code preClears} needs a live command buffer and is not covered here.
 */
class DeferredMainPreClearAttachContractTest {

    private static final int DEPTH_BUFFER_BIT = 0x0100;
    private static final long OTHER_TARGET = 0x55L;

    private double savedClearDepth;

    @BeforeEach
    void saveClearDepth() {
        this.savedClearDepth = FramebufferClearState.current().depth();
        FramebufferClearState.current().clearDepth(0.0D);
    }

    @AfterEach
    void restoreClearDepth() {
        FramebufferClearState.current().clearDepth(this.savedClearDepth);
    }

    @Test
    void theAcceptPathCloseTakesTheClearBeforeALaterModelGroup() throws ReflectiveOperationException {
        Lane2ImmediateRecorder recorder = recorder();
        recorder.facet$deferDepthOnlyMainClear(DEPTH_BUFFER_BIT);

        openGroup(recorder, 0L);
        recorder.closeCurrentImmediateGroup();
        recorder.facet$queueImmediateGroup(modelGroup());

        assertEquals(2, recorder.immediateGroups.size());
        assertZeroDepthClear(recorder.immediateGroups.get(0));
        assertNull(recorder.immediateGroups.get(1).preClears,
                "the clear is spent by the first group it orders, not replayed in front of the model");
        assertNull(recorder.deferredMainPreClear);
    }

    @Test
    void theQueueEntryStillTakesTheClear() throws ReflectiveOperationException {
        Lane2ImmediateRecorder recorder = recorder();
        recorder.facet$deferDepthOnlyMainClear(DEPTH_BUFFER_BIT);

        recorder.facet$queueImmediateGroup(modelGroup());

        assertZeroDepthClear(recorder.immediateGroups.get(0));
        assertNull(recorder.deferredMainPreClear);
    }

    @Test
    void anotherTargetsGroupLeavesTheClearWaiting() throws ReflectiveOperationException {
        Lane2ImmediateRecorder recorder = recorder();
        recorder.facet$deferDepthOnlyMainClear(DEPTH_BUFFER_BIT);

        openGroup(recorder, OTHER_TARGET);
        recorder.closeCurrentImmediateGroup();

        assertNull(recorder.immediateGroups.get(0).preClears);
        assertNotNull(recorder.deferredMainPreClear, "the main clear still waits for a main group");
    }

    @Test
    void aGroupOpenedBeforeTheClearIsQueuedWithoutIt() throws ReflectiveOperationException {
        Lane2ImmediateRecorder recorder = recorder();
        openGroup(recorder, 0L);

        recorder.facet$deferDepthOnlyMainClear(DEPTH_BUFFER_BIT);

        assertEquals(1, recorder.immediateGroups.size(), "the earlier group is closed ahead of the clear");
        assertNull(recorder.immediateGroups.get(0).preClears);

        openGroup(recorder, 0L);
        recorder.closeCurrentImmediateGroup();

        assertZeroDepthClear(recorder.immediateGroups.get(1));
    }

    private static void assertZeroDepthClear(ImmediateGroup group) {
        assertNotNull(group.preClears, "the group takes the deferred clear");
        assertEquals(1, group.preClears.size());
        assertEquals(DEPTH_BUFFER_BIT, group.preClears.get(0).mask);
        assertEquals(0.0D, group.preClears.get(0).depth);
    }

    private static void openGroup(Lane2ImmediateRecorder recorder, long target) throws ReflectiveOperationException {
        recorder.currentImmediateMesh = TestInstances.allocate(VulkanDynamicMesh.class);
        recorder.currentGroupTarget = target;
        recorder.currentGroupUsed = true;
    }

    private static ImmediateGroup modelGroup() throws ReflectiveOperationException {
        return ImmediateGroup.obtain(TestInstances.allocate(VulkanDynamicMesh.class), new float[16], new float[16],
                VulkanImmediateFormats.ITEM, 7, 11L, null, 0L);
    }

    private static Lane2ImmediateRecorder recorder() throws ReflectiveOperationException {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        setField(context, "submitReasons", new LinkedHashMap<String, Integer>());
        setField(context, "retiredSlabBuffers", new ArrayList<>());
        setField(context, "deviceLocalSlabsByType", new HashMap<>());
        setField(context, "hostVisibleSlabsByType", new HashMap<>());
        setField(context, "deviceLocalImageSlabsByType", new HashMap<>());
        setField(context, "frameTargetImageSlabsByType", new HashMap<>());

        BackendDiagnostics reports = new BackendDiagnostics();
        FrameCoordinator frame = new FrameCoordinator(context, reports);
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(context, frame, reports);
        frame.funnel = recorder;
        return recorder;
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
