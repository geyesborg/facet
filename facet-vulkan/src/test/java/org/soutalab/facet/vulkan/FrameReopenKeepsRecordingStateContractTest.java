package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test: a frame begun while the previous one is still open keeps the owner state the
 * open frame's recording advanced.
 * <p>
 * The Lane 2 window flush begins a frame for every window, and the earlier windows' commands stay
 * in the frame's unified buffer and reach the queue with it. Rolling the owner state back at that
 * implicit reopen put the first-acquire flag and the tracked layouts behind commands that were
 * still submitted: the next acquire skipped the wait on the depth image the converter had written
 * (SYNC-HAZARD-WRITE-AFTER-WRITE on the first loading frame), and took the self-transition path for
 * a colour image a present had moved to PRESENT_SRC_KHR (VUID 09592 at the title screen). Only the
 * seats that discard a recording roll back; {@link FrameDiscardRollbackContractTest} pins those.
 * <p>
 * Executed on an unconstructed target shell, the same way as the discard test: the field writes
 * are the advances recordAcquireBarriers performs.
 */
class FrameReopenKeepsRecordingStateContractTest {

    private static final int PRESENT_SRC = org.lwjgl.vulkan.KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

    private static Object getField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setField(Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** An unconstructed target with the two collaborators snapshotRecording dereferences wired up. */
    private static GllessFrameTarget shell() throws ReflectiveOperationException {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        Class<?> pairClass = Class.forName("org.soutalab.facet.vulkan.GllessFrameTarget$Pair");
        java.lang.reflect.Constructor<?> pairConstructor = pairClass.getDeclaredConstructor(
                GllessFrameTarget.class, String.class, boolean.class);
        pairConstructor.setAccessible(true);
        setField(target, "defaultPair", pairConstructor.newInstance(target, "default", false));
        setField(target, "chainPairs",
                new it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<>());
        return target;
    }

    @Test
    void reopenKeepsTheFirstAcquireAdvance() throws Exception {
        GllessFrameTarget target = shell();
        setField(target, "firstAcquire", true);
        setField(target, "neverCleared", true);

        target.beginFrame();
        // The first acquire of the open frame, as recordAcquireBarriers advances it.
        setField(target, "firstAcquire", false);
        setField(target, "colorImageLayout", GllessFrameTarget.COLOR_RENDER_LAYOUT);
        setField(target, "depthImageLayout", GllessFrameTarget.DEPTH_RENDER_LAYOUT);
        setField(target, "neverCleared", false);

        // The next window begins a frame while this one is still open: its commands stay recorded.
        target.beginFrame();

        assertEquals(Boolean.FALSE, getField(target, "firstAcquire"),
                "the first acquire is still in the buffer, so the next acquire is not a first one");
        assertEquals(GllessFrameTarget.DEPTH_RENDER_LAYOUT, getField(target, "depthImageLayout"),
                "the depth image stays in the layout the recorded acquire moved it to");
        assertEquals(Boolean.FALSE, getField(target, "neverCleared"),
                "the clear the open frame consumed is not owed again");
    }

    @Test
    void reopenKeepsALayoutAPresentLeft() throws Exception {
        GllessFrameTarget target = shell();
        setField(target, "firstAcquire", false);
        setField(target, "colorImageLayout", GllessFrameTarget.COLOR_RENDER_LAYOUT);
        setField(target, "depthImageLayout", GllessFrameTarget.DEPTH_RENDER_LAYOUT);

        target.beginFrame();
        // The open frame's present moved the colour image to PRESENT_SRC_KHR.
        setField(target, "colorImageLayout", PRESENT_SRC);

        target.beginFrame();

        assertEquals(PRESENT_SRC, target.colorImageLayout(),
                "the tracked layout stays the one the still-recorded present left");
        assertFalse(GllessFrameTarget.layoutsAreSelfTransitions(
                        target.colorImageLayout(), GllessFrameTarget.COLOR_RENDER_LAYOUT,
                        (Integer) getField(target, "depthImageLayout"),
                        GllessFrameTarget.DEPTH_RENDER_LAYOUT),
                "the next acquire records the transition out of PRESENT_SRC_KHR");
    }

    @Test
    void anExplicitAbandonAfterAReopenStillRollsBack() throws Exception {
        GllessFrameTarget target = shell();
        setField(target, "firstAcquire", false);
        setField(target, "colorImageLayout", GllessFrameTarget.COLOR_RENDER_LAYOUT);
        setField(target, "depthImageLayout", GllessFrameTarget.DEPTH_RENDER_LAYOUT);

        target.beginFrame();
        target.beginFrame();
        setField(target, "colorImageLayout", PRESENT_SRC);
        target.abandonFrame("contract test discard");

        assertEquals(GllessFrameTarget.COLOR_RENDER_LAYOUT, target.colorImageLayout(),
                "a discarded recording still rolls back to where its frame began");
        assertTrue((Integer) getField(target, "abandonedFrames") >= 1, "the abandon is counted");
    }
}
