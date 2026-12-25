package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 100 under #1822: {@code PackFrameExecutor.graphLiveHandles} - the
 * union of view/sampler handles live graph variants name - was a boxed
 * {@code HashSet<Long>}. Handles are Vulkan longs far outside the Long cache,
 * added per built variant and probed per retired handle in the
 * once-per-frame retirement check, so each add and each probe allocated a
 * {@code Long}. The set is now a primitive {@link LongOpenHashSet}; the only
 * production operations are add (variant build), contains (retirement check)
 * and clear (pool retire), and their semantics must not move: duplicates
 * collapse, an unrecorded handle answers absent, and clear empties the set
 * so a retired pool's handles no longer match.
 * <p>
 * The executor needs a live device to construct, so this is a structural seat
 * per AGENTS.md: the declared field type is pinned by reflection and the
 * add/contains/clear contract is executed on the field's own set instance
 * (installed on an unconstructed executor, whose field initialisers do not
 * run).
 */
class PackFrameExecutorGraphLiveHandlesPrimitiveContractTest {

    @Test
    void graphLiveHandlesIsPrimitiveAndKeepsAddContainsClearSemantics() throws Exception {
        Field field = PackFrameExecutor.class.getDeclaredField("graphLiveHandles");
        assertEquals(LongOpenHashSet.class, field.getType(),
                "graphLiveHandles must be a primitive long set, got " + field.getType());

        PackFrameExecutor executor = TestInstances.allocate(PackFrameExecutor.class);
        field.setAccessible(true);
        LongOpenHashSet handles = new LongOpenHashSet();
        field.set(executor, handles);
        assertTrue(field.get(executor) == handles, "the installed set is the field's set");

        long view = 0x00007f12_34567890L;
        long sampler = 0x00007f12_34567898L;
        assertFalse(handles.contains(view), "an unrecorded handle answers absent");
        assertTrue(handles.add(view), "first add of a handle records it");
        assertFalse(handles.add(view), "a duplicate add collapses, as the boxed set's did");
        assertTrue(handles.add(sampler));
        assertTrue(handles.contains(view));
        assertTrue(handles.contains(sampler));
        assertEquals(2, handles.size());

        // Extreme handle values round-trip exactly; nothing is a sentinel.
        assertTrue(handles.add(0L));
        assertTrue(handles.add(-1L));
        assertTrue(handles.add(Long.MAX_VALUE));
        assertTrue(handles.add(Long.MIN_VALUE));
        assertTrue(handles.contains(0L));
        assertTrue(handles.contains(-1L));
        assertTrue(handles.contains(Long.MAX_VALUE));
        assertTrue(handles.contains(Long.MIN_VALUE));
        assertFalse(handles.contains(1L), "a neighbouring handle is still absent");

        // Pool retire clears: previously live handles no longer match, and the
        // set accepts fresh handles afterwards.
        handles.clear();
        assertEquals(0, handles.size());
        assertFalse(handles.contains(view), "clear empties the live-handle union");
        assertFalse(handles.contains(Long.MAX_VALUE));
        assertTrue(handles.add(view), "the cleared set records fresh handles");
        assertTrue(handles.contains(view));
    }
}
