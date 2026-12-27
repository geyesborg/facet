package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hud.HudCacheRuntime;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every way the recorder queues a main-target group while the HUD cache is capturing must reach
 * {@link HudCacheRuntime#noteRedirectedDraw()}. Without that note a capture whose draws were lost looks like an
 * empty HUD, and the HUD disappears instead of being captured again.
 */
class HudRedirectedDrawNoteTest {

    private static final long MAIN_TARGET = 0L;
    private static final long OTHER_TARGET = 0x55L;

    @BeforeEach
    void startCapturing() throws ReflectiveOperationException {
        resetRuntime();
        runtimeField("redirectActive").setBoolean(null, true);
    }

    @AfterEach
    void resetRuntime() throws ReflectiveOperationException {
        Method reset = HudCacheRuntime.class.getDeclaredMethod("resetForTest");
        reset.setAccessible(true);
        reset.invoke(null);
    }

    @Test
    void closedBatchIsNoted() throws ReflectiveOperationException {
        assertNoted(true, true, MAIN_TARGET, false);
    }

    @Test
    void queuedModelGroupIsNoted() throws ReflectiveOperationException {
        assertNoted(true, true, MAIN_TARGET, true);
    }

    @Test
    void groupForAnotherFramebufferIsNotNoted() throws ReflectiveOperationException {
        assertNoted(false, true, OTHER_TARGET, false);
        assertNoted(false, true, OTHER_TARGET, true);
    }

    @Test
    void groupDrawnStraightToTheFrameIsNotNoted() throws ReflectiveOperationException {
        assertNoted(false, false, MAIN_TARGET, false);
        assertNoted(false, false, MAIN_TARGET, true);
    }

    private static void assertNoted(boolean expected, boolean redirect, long target, boolean queuedDirectly)
            throws ReflectiveOperationException {
        Lane2ImmediateRecorder recorder = recorder();
        recorder.hudCacheRedirectActive = redirect;
        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        if (queuedDirectly) {
            recorder.facet$queueImmediateGroup(ImmediateGroup.obtain(mesh, new float[16], new float[16],
                    VulkanImmediateFormats.ITEM, 7, 11L, null, target));
        } else {
            recorder.currentImmediateMesh = mesh;
            recorder.currentGroupTarget = target;
            recorder.currentGroupUsed = true;
            recorder.closeCurrentImmediateGroup();
        }
        assertEquals(1, recorder.immediateGroups.size());
        assertEquals(expected, runtimeField("cycleDrew").getBoolean(null));
    }

    private static Field runtimeField(String name) throws ReflectiveOperationException {
        Field field = HudCacheRuntime.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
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
