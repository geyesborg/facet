package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The world-to-GUI depth boundary (contract SM-4), pinned at the recorder
 * level: a group offered inside the world pass tests against the depth the
 * terrain pass wrote, and that depth is only valid until the GUI stage draws -
 * one of its quads is a full-screen ortho quad with depth test and depth write
 * both on at z = 0.50, after which every pending world group fails its LEQUAL
 * test while its draw is still counted. So {@code endWorldPass} is an ordering
 * boundary: whatever is still pending when it runs is flushed there, in a
 * window whose depth is the terrain's, and groups offered after it belong to
 * the GUI stage and defer exactly as before - the boundary drains the accept
 * order up to its own point and never reaches forward past it.
 * <p>
 * The bare harness runs the replacement-announced form of the flush (the
 * deterministic funnel shape {@link BugHunt3RecorderContractTest} uses): the
 * boundary's groups are counted as dropped at the replacement rather than
 * drawn, which is the same queue-emptying outcome read from the loss side -
 * what this test pins is that the boundary, and only the boundary, empties
 * the world pass' queue.
 */
class WorldToGuiDepthBoundaryTest {

    @Test
    void aWorldGroupIsFlushedAtTheWorldBoundary() throws Exception {
        Lane2ImmediateRecorder backend = newBackend();
        backend.targetRegistry.noteReplacementAnnounced();
        backend.immediateGroups.add(group(0L));
        backend.immediateGroups.add(group(0L));
        assertEquals(2, backend.immediateGroups.size());

        backend.endWorldPass();

        assertEquals(0, backend.immediateGroups.size(),
                "nothing offered in the world pass may stay pending across the boundary:"
                        + " the GUI stage's z = 0.50 quad would depth-kill it while counting its draw");
        assertEquals(1, backend.terrainStatistics.worldPassBoundaryFlushes(),
                "the boundary flush that emptied the queue is counted once");
        assertEquals(2, backend.immediateStatistics.postAcceptDroppedGroups(),
                "the replacement form counts the boundary's groups as dropped, by name,"
                        + " rather than claiming a draw that cannot happen");
    }

    @Test
    void aGroupOfferedAfterTheBoundaryDefersPastIt() throws Exception {
        Lane2ImmediateRecorder backend = newBackend();
        backend.targetRegistry.noteReplacementAnnounced();
        backend.immediateGroups.add(group(0L));
        backend.endWorldPass();
        assertEquals(0, backend.immediateGroups.size());
        assertEquals(1, backend.terrainStatistics.worldPassBoundaryFlushes());

        backend.immediateGroups.add(group(0L));
        assertEquals(1, backend.immediateGroups.size(),
                "a group offered after the boundary belongs to the GUI stage: the world"
                        + " boundary already ran and does not reach forward to it - it defers"
                        + " to its own stage's windows exactly as before");

        backend.endWorldPass();
        assertEquals(0, backend.immediateGroups.size(),
                "the next ordering boundary drains it in its turn");
        assertEquals(2, backend.terrainStatistics.worldPassBoundaryFlushes());
    }

    @Test
    void anEmptyWorldPassCountsNoBoundaryFlush() throws Exception {
        Lane2ImmediateRecorder backend = newBackend();
        backend.endWorldPass();
        assertEquals(0, backend.terrainStatistics.worldPassBoundaryFlushes(),
                "a boundary with nothing pending is not a flush and must not count as one");
    }

    @Test
    void anOpenGroupAloneCountsAsBoundaryPending() {
        // #2547: the selection outline can be the still-open group at the boundary
        // with an empty queue (nothing after it in the world pass closes it when a
        // screen is open). The boundary guard must see it, or it crosses into the
        // GUI stage and is closed/stamped as UI by the first inventory offer.
        assertTrue(Lane2ImmediateRecorder.facet$worldBoundaryHasPending(true, true, false),
                "an open group with an empty queue is boundary-pending");
        assertTrue(Lane2ImmediateRecorder.facet$worldBoundaryHasPending(true, false, true),
                "a geometry lease with an empty queue is boundary-pending");
        assertTrue(Lane2ImmediateRecorder.facet$worldBoundaryHasPending(false, false, false),
                "queued groups are boundary-pending");
        assertFalse(Lane2ImmediateRecorder.facet$worldBoundaryHasPending(true, false, false),
                "nothing queued and nothing open is not a flush");
    }

    // ------------------------------------------------------------------ harness

    private static Lane2ImmediateRecorder newBackend() throws Exception {
        Lane2ImmediateRecorder backend = TestInstances.allocate(Lane2ImmediateRecorder.class);
        setField(backend, "targetRegistry", new RenderTargetRegistry());
        setField(backend, "immediateStatistics", new ImmediateStatistics());
        setField(backend, "terrainStatistics", new TerrainStatistics());
        setField(backend, "fontBatch", new FontBatch());
        setField(backend, "immediateGroups", new ArrayList<ImmediateGroup>());
        setField(backend, "keptImmediateGroups", new ArrayList<ImmediateGroup>());
        setField(backend, "postAcceptDroppedByFormat", new int[VulkanImmediateFormats.COUNT]);
        // E7: the frame state lives on the FrameCoordinator the funnel points at; the
        // flush path reads the current frame id through it.
        setField(backend, "frame",
                TestInstances.allocate(FrameCoordinator.class));
        // Unconstructed allocation skips the field initialisers, so the count cache starts at
        // 0/0/0 here - a state the real backend never has (its initialisers set
        // MIN_VALUE / -1). Installed by hand, as in GroupQueueMutationStampTest.
        setField(backend, "cachedCountTarget", Long.valueOf(Long.MIN_VALUE));
        setField(backend, "cachedCountMutation", Long.valueOf(-1L));
        return backend;
    }

    /** A group for {@code target} whose mesh is non-empty, which is what {@code countGroupsForTarget} requires. */
    private static ImmediateGroup group(long target) throws Exception {
        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        setField(mesh, "indexCount", Integer.valueOf(6));
        setField(mesh, "vertexCount", Integer.valueOf(4));
        ImmediateGroup group = ImmediateGroup.obtain(mesh, new float[16], new float[16],
                VulkanImmediateFormats.ITEM, 7, 11L, null, target);
        group.batches = 1;
        return group;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
