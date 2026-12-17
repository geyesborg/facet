package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for #1879: a frame recording that is discarded before submission must roll the
 * frame target's owner state back to what it was before the frame began. The defect was that
 * {@code recordAcquireBarriers} advances the tracked layout at record time, while the BH-26
 * rollback was wired only into the Lane 2 window-flush seats - a first acquire recorded into a
 * frame that the coordinator then discarded (gpuStalled branch, refused submit) or abandoned
 * (fence-wait {@code abandonFrame}) left the tracked layout at COLOR_RENDER_LAYOUT with the real
 * image still UNDEFINED, and every later acquire took the self-transition fast path and never
 * re-recorded the transition (VUID 09600, terrain black).
 * <p>
 * Execution half: the lifecycle is driven on an unconstructed target shell - beginFrame arms the
 * snapshot, the field writes below are exactly the advances recordAcquireBarriers performs
 * (firstAcquire, the two tracked layouts, neverCleared), and abandonFrame must restore all of
 * them. Recording the barriers themselves needs a live command buffer, so the coordinator's
 * discard seats stay source-shape contracts per AGENTS.md (a call-site shape no execution can
 * prove), pinned in the last test.
 */
class FrameDiscardRollbackContractTest {

    private static final int UNDEFINED = org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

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
        // Pair is a private inner class: load and construct it reflectively, no compile-time name.
        Class<?> pairClass = Class.forName("org.soutalab.facet.vulkan.GllessFrameTarget$Pair");
        java.lang.reflect.Constructor<?> pairConstructor = pairClass.getDeclaredConstructor(
                GllessFrameTarget.class, String.class, boolean.class);
        pairConstructor.setAccessible(true);
        setField(target, "defaultPair", pairConstructor.newInstance(target, "default", false));
        setField(target, "chainPairs",
                new it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<>());
        return target;
    }

    /** The owner-state advances recordAcquireBarriers performs for a first, attached acquire. */
    private static void advanceAsFirstAcquire(GllessFrameTarget target)
            throws ReflectiveOperationException {
        setField(target, "firstAcquire", false);
        setField(target, "colorImageLayout", GllessFrameTarget.COLOR_RENDER_LAYOUT);
        setField(target, "depthImageLayout", GllessFrameTarget.DEPTH_RENDER_LAYOUT);
        setField(target, "neverCleared", false);
    }

    @Test
    void abandonRollsBackTheFirstAcquireAdvance() throws Exception {
        GllessFrameTarget target = shell();
        setField(target, "firstAcquire", true);
        setField(target, "neverCleared", true);
        assertEquals(UNDEFINED, target.colorImageLayout(), "a fresh target tracks UNDEFINED");

        target.beginFrame();
        advanceAsFirstAcquire(target);
        assertEquals(GllessFrameTarget.COLOR_RENDER_LAYOUT, target.colorImageLayout(),
                "the acquire advanced the tracked layout at record time");

        target.abandonFrame("contract test discard");

        assertEquals(UNDEFINED, target.colorImageLayout(),
                "the discard rolls the tracked colour layout back to UNDEFINED");
        assertEquals(UNDEFINED, getField(target, "depthImageLayout"),
                "the discard rolls the tracked depth layout back to UNDEFINED");
        assertEquals(Boolean.TRUE, getField(target, "firstAcquire"),
                "the discard restores the first-acquire flag");
        assertEquals(Boolean.TRUE, getField(target, "neverCleared"),
                "the discard restores the never-cleared flag (the consumed clear is owed again)");
        assertEquals(1, getField(target, "abandonedFrames"), "the abandon is still counted");
        assertFalse(GllessFrameTarget.layoutsAreSelfTransitions(
                        target.colorImageLayout(), GllessFrameTarget.COLOR_RENDER_LAYOUT,
                        (Integer) getField(target, "depthImageLayout"),
                        GllessFrameTarget.DEPTH_RENDER_LAYOUT),
                "the next acquire is not a self-transition: it records the real transition again");
    }

    @Test
    void aSecondAbandonWithoutANewFrameDoesNotRollBackTwice() throws Exception {
        GllessFrameTarget target = shell();
        setField(target, "firstAcquire", true);
        setField(target, "neverCleared", true);
        target.beginFrame();
        advanceAsFirstAcquire(target);
        target.abandonFrame("first discard");
        // A later frame advances and is abandoned through its own beginFrame snapshot; the
        // disarmed first snapshot must not resurrect the older state over it.
        target.beginFrame();
        advanceAsFirstAcquire(target);
        target.abandonFrame("second discard");
        assertEquals(UNDEFINED, target.colorImageLayout());
        assertEquals(2, getField(target, "abandonedFrames"));
    }

    @Test
    void coordinatorDiscardSeatsAreWiredToTheRollback() throws Exception {
        String coordinator = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java"),
                StandardCharsets.UTF_8);
        int begin = coordinator.indexOf("void beginFrame(boolean modFboRequested)");
        assertTrue(begin >= 0, "missing FrameCoordinator.beginFrame");
        int snapshot = coordinator.indexOf("snapshotRecording(this.frameRecordingSnapshot)", begin);
        int finish = coordinator.indexOf("void facet$finishFrameBuffer()", begin);
        assertTrue(snapshot > begin && snapshot < finish,
                "beginFrame captures the frame recording snapshot before the frame records");

        String finishBody = coordinator.substring(finish);
        int stall = finishBody.indexOf("if (this.gpuStalled)");
        int stallRollback = finishBody.indexOf("facet$rollbackFrameRecording()", stall);
        int stallDrop = finishBody.indexOf("dropDeferredRelease()", stall);
        assertTrue(stall >= 0 && stallRollback > stall && stallDrop > stallRollback,
                "the gpuStalled discard rolls the recording back before dropping the deferred release");
        int catchSeat = finishBody.indexOf("} catch (RuntimeException | Error failure) {", stall);
        int catchRollback = finishBody.indexOf("facet$rollbackFrameRecording()", catchSeat);
        int rethrow = finishBody.indexOf("throw failure;", catchSeat);
        assertTrue(catchSeat > stall && catchRollback > catchSeat && rethrow > catchRollback,
                "the refused-submit catch rolls the recording back before rethrowing");
    }
}
