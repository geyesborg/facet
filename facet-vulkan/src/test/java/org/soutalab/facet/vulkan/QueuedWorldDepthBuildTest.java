package org.soutalab.facet.vulkan;

import java.lang.reflect.Field;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The game thread queues a frame while the worker's flags still describe the frame before it. Reading
 * {@code vanillaHiZBuiltThisFrame} there dropped the world depth build of every other frame. The frame's end then
 * built the pyramid from the depth the pause menu's background had written over the whole screen, and the next frame
 * hid terrain that was in plain view.
 */
class QueuedWorldDepthBuildTest {

    @Test
    void aQueuedFrameBuildsItsOwnDepthWhateverThePreviousFrameDid() throws Exception {
        assertEquals(1, queuedBuilds(false));
        assertEquals(1, queuedBuilds(true), "the flag is the previous frame's");
    }

    @Test
    void aFrameRecordedDirectlyIsNotBuiltTwice() throws Exception {
        Lane2ImmediateRecorder recorder = recorder(true);
        recorder.recordPreHandWorldHiZ();
        assertEquals(0L, recorder.frame.worldEndHiZSilentBuiltAlready, "the build seat is not entered again");
    }

    private static int queuedBuilds(boolean previousFrameBuilt) throws Exception {
        Lane2ImmediateRecorder recorder = recorder(previousFrameBuilt);
        FullFrameRenderThread.DeferredFramePacket packet =
                new FullFrameRenderThread.DeferredFramePacket(2L, 1, ignored -> { });
        recorder.frame.activeDeferredPacket = packet;
        recorder.frame.deferredFrameActive = true;
        recorder.recordPreHandWorldHiZ();
        return (int) packet.ops.stream()
                .filter(op -> op.kind == FullFrameRenderThread.OP_PRE_HAND_HIZ).count();
    }

    private static Lane2ImmediateRecorder recorder(boolean built) throws Exception {
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        set(recorder, "frame", new FrameCoordinator(null, null));
        set(recorder, "worldPassActive", true);
        set(recorder, "immediateGroups", new ArrayList<>());
        Field font = Lane2ImmediateRecorder.class.getDeclaredField("fontBatch");
        Object batch = TestInstances.allocate(font.getType());
        Field retained = font.getType().getDeclaredField("retained");
        retained.setAccessible(true);
        retained.set(batch, new java.util.ArrayDeque<>());
        set(recorder, "fontBatch", batch);
        Field fast = Lane2ImmediateRecorder.class.getDeclaredField("vanillaFastPath");
        set(recorder, "vanillaFastPath", TestInstances.allocate(fast.getType()));
        recorder.frame.vanillaHiZBuiltThisFrame = built;
        return recorder;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = Lane2ImmediateRecorder.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
