package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hud.HudGroupClass;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for zero-side-effect Lane2 overhead reductions:
 * - HudGroupClass.needsPublishedTargetCheck matches classify() sensitivity exactly.
 * - Lane2ImmediateRecorder.facet$queuedForTarget two-slot mutation-keyed cache stays exact.
 */
final class Lane2ZeroOverheadContractTest {

    @Test
    void needsPublishedTargetCheckMatchesClassifySensitivityExactly() {
        int[][] states = {
                null,
                new int[14],
                new int[] { 1, 6, 7, 1, 0, 0, 0, 0, 0, 1, 7, 0x7, 0, 0, 0 }, // depthTest
                new int[] { 1, 6, 7, 0, 1, 0, 0, 0, 0, 1, 7, 0x7, 0, 0, 0 }, // depthWrite
                new int[] { 1, 6, 7, 0, 0, 0, 0, 0, 0, 1, 7, 0x3, 0, 0, 0 }, // partial mask
                new int[] { 1, 6, 7, 0, 0, 0, 0, 0, 0, 1, 7, 0x7, 0, 0, 0 }, // OVER on main
                new int[] { 0, 6, 7, 0, 0, 0, 0, 0, 0, 1, 7, 0x7, 0, 0, 0 }, // REPLACE on main
        };
        for (int[] state : states) {
            for (boolean mainTarget : new boolean[] { false, true }) {
                HudGroupClass.Category withoutSample = HudGroupClass.classify(state, mainTarget, false);
                HudGroupClass.Category withSample = HudGroupClass.classify(state, mainTarget, true);
                boolean sensitive = withoutSample != withSample;
                assertEquals(sensitive, HudGroupClass.needsPublishedTargetCheck(state, mainTarget));
            }
        }
    }

    @Test
    void queuedForTargetTwoSlotCacheRespectsGroupQueueMutation() throws Exception {
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        Field groupsField = Lane2ImmediateRecorder.class.getDeclaredField("immediateGroups");
        groupsField.setAccessible(true);
        List<ImmediateGroup> groups = new ArrayList<>();
        groupsField.set(recorder, groups);

        // Empty queue returns false immediately.
        assertFalse(recorder.facet$queuedForTarget(10L));
        assertFalse(recorder.facet$queuedForTarget(20L));

        ImmediateGroup g10 = TestInstances.allocate(ImmediateGroup.class);
        Field targetField = ImmediateGroup.class.getDeclaredField("target");
        targetField.setAccessible(true);
        targetField.setLong(g10, 10L);

        groups.add(g10);
        recorder.groupQueueMutation = 1L;
        assertTrue(recorder.facet$queuedForTarget(10L));
        assertFalse(recorder.facet$queuedForTarget(20L));
        // Alternating cache hits on both slots stay exact.
        assertTrue(recorder.facet$queuedForTarget(10L));
        assertFalse(recorder.facet$queuedForTarget(20L));

        // Mutation swap: replace target 10 with target 20 and bump mutation stamp.
        ImmediateGroup g20 = TestInstances.allocate(ImmediateGroup.class);
        targetField.setLong(g20, 20L);
        groups.clear();
        groups.add(g20);
        recorder.groupQueueMutation = 2L;
        assertFalse(recorder.facet$queuedForTarget(10L));
        assertTrue(recorder.facet$queuedForTarget(20L));

        // Clearing queue returns false even without bumping mutation.
        groups.clear();
        assertFalse(recorder.facet$queuedForTarget(20L));
    }
}
