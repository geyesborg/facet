package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 110 under #1822: the timing drain's per-frame scratch maps
 * ({@code framePackNanosScratch}/{@code frameNativeNanosScratch}) were boxed
 * {@code LinkedHashMap<String, Long>}s, and every measured pass slot folded into them through
 * {@code merge(name, Long.valueOf(passNanos), Long::sum)} - two {@code Long} boxes per slot per
 * frame on the frame path, for a sum that never escapes the drain. They are now
 * {@link Object2LongLinkedOpenHashMap}s folded with {@code addTo}. The semantics that must not
 * move: slots sharing a name sum into one entry, names keep first-seen order for the fold into
 * the persistent timing maps, a measured 0 stays a stored entry distinct from absent, and the
 * scratch clears for the next snapshot without residue.
 */
class FrameTimingScratchPrimitiveContractTest {

    @Test
    @DisplayName("both timing scratch maps are declared primitive-valued linked maps")
    void scratchMapsArePrimitive() throws Exception {
        for (String name : new String[] {"framePackNanosScratch", "frameNativeNanosScratch"}) {
            Field field = FrameCoordinator.class.getDeclaredField(name);
            assertEquals(Object2LongLinkedOpenHashMap.class, field.getType(),
                    name + " must hold primitive long values, not boxed Longs");
        }
    }

    @Test
    @DisplayName("the addTo fold sums shared names, keeps first-seen order and stores a measured zero")
    void foldSumsInFirstSeenOrder() {
        Object2LongLinkedOpenHashMap<String> scratch = new Object2LongLinkedOpenHashMap<>();
        // A pack stage's subpasses share one name; a native stage can revisit a name in one frame.
        scratch.addTo("shadow", 100L);
        scratch.addTo("gbuffers", 250L);
        scratch.addTo("shadow", 40L);
        scratch.addTo("composite", 0L);
        scratch.addTo("gbuffers", 50L);

        assertEquals(140L, scratch.getLong("shadow"));
        assertEquals(300L, scratch.getLong("gbuffers"));
        assertTrue(scratch.containsKey("composite"), "a measured 0 is a stored entry, as merge stored it");
        assertEquals(0L, scratch.getLong("composite"));
        assertFalse(scratch.containsKey("deferred"), "an unmeasured name stays absent");
        assertEquals(3, scratch.size());

        // The fold into the persistent map, in the order the drain performs it.
        Map<String, Long> persistent = new LinkedHashMap<>();
        for (Object2LongMap.Entry<String> entry : scratch.object2LongEntrySet()) {
            persistent.put(entry.getKey(), entry.getLongValue());
        }
        List<String> order = new ArrayList<>(persistent.keySet());
        assertEquals(java.util.Arrays.asList("shadow", "gbuffers", "composite"), order,
                "names reach the persistent map in first-seen order, as the LinkedHashMap scratch sent them");
        assertEquals(Long.valueOf(140L), persistent.get("shadow"));
        assertEquals(Long.valueOf(0L), persistent.get("composite"));

        scratch.clear();
        assertTrue(scratch.isEmpty(), "the next snapshot starts from an empty scratch");
        scratch.addTo("shadow", 7L);
        assertEquals(7L, scratch.getLong("shadow"), "clear leaves no residue in the sum");
    }
}
