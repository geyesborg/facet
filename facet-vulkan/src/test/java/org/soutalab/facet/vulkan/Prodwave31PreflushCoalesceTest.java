package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * prodwave31 (q-facet-v040-0837): the terrain entry calls
 * {@code facet$preflushBeforeTerrain} once per layer, but only the first
 * call in a frame can drain anything - the queued pre-terrain work (sky,
 * void plane, sun) sits ahead of the first layer and nothing queues
 * immediate work between layer entries. Repeat calls in the same frame
 * with the queue in flushPendingBeforeGlDraw's own no-work state must
 * return early instead of re-taking the terrainPreflush bracket and the
 * full flush path. Work queued after the first flush must still drain:
 * the second call below queues a group and takes the full path.
 */
class Prodwave31PreflushCoalesceTest {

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

    private static Lane2ImmediateRecorder funnel() throws Exception {
        Lane2ImmediateRecorder funnel = TestInstances.allocate(Lane2ImmediateRecorder.class);
        setField(funnel, Lane2ImmediateRecorder.class, "targetRegistry", new RenderTargetRegistry());
        setField(funnel, Lane2ImmediateRecorder.class, "immediateStatistics", new ImmediateStatistics());
        setField(funnel, Lane2ImmediateRecorder.class, "fontBatch", new FontBatch());
        setField(funnel, Lane2ImmediateRecorder.class, "immediateGroups",
                new java.util.ArrayList<ImmediateGroup>());
        setField(funnel, Lane2ImmediateRecorder.class, "postAcceptDroppedByFormat",
                new int[VulkanImmediateFormats.COUNT]);
        setField(funnel, Lane2ImmediateRecorder.class, "frame",
                TestInstances.allocate(FrameCoordinator.class));
        return funnel;
    }

    @Test
    void repeatEmptyPreflushInSameFrameCoalesces() throws Exception {
        Lane2ImmediateRecorder funnel = funnel();

        funnel.facet$preflushBeforeTerrain();
        funnel.facet$preflushBeforeTerrain();
        funnel.facet$preflushBeforeTerrain();

        assertEquals(1L, longField(funnel, Lane2ImmediateRecorder.class, "preflushFrames"),
                "only the first pre-terrain flush in a frame may run the full path");
        assertEquals(2L, longField(funnel, Lane2ImmediateRecorder.class, "preflushCoalesced"),
                "the two repeat layer calls must be counted as coalesced");
    }

    @Test
    void workQueuedAfterFirstFlushStillDrains() throws Exception {
        Lane2ImmediateRecorder funnel = funnel();
        funnel.targetRegistry.noteReplacementAnnounced();

        funnel.facet$preflushBeforeTerrain();
        assertEquals(1L, longField(funnel, Lane2ImmediateRecorder.class, "preflushFrames"));

        ImmediateGroup queued = ImmediateGroup.obtain(
                null, new float[16], new float[16], VulkanImmediateFormats.ITEM, 7, 11L, null, 0L);
        queued.batches = 3;
        funnel.immediateGroups.add(queued);
        funnel.facet$preflushBeforeTerrain();

        assertEquals(2L, longField(funnel, Lane2ImmediateRecorder.class, "preflushFrames"),
                "a call holding queued work must take the full flush path, not the coalesced return");
        assertEquals(0L, longField(funnel, Lane2ImmediateRecorder.class, "preflushCoalesced"));
        assertTrue(funnel.immediateGroups.isEmpty(),
                "queued work must be drained by the second call");
    }
}
