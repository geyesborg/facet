package org.soutalab.facet.glcompat.backend;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * perfnext8: the live-query ledger was a boxed {@code HashMap<Integer, Integer>}
 * even though every key is a query id (minted from 1 upward, past the Integer
 * cache within a session) and every value a plain GL target enum. Each
 * gen/begin/counter dispatch and each result read paid two boxings. The ledger
 * is now a primitive {@link Int2IntOpenHashMap}; the semantics that must not
 * move are that absence and a recorded 0 answer identically on the result path
 * (a never-begun query reads 0), while {@code isQuery} still distinguishes a
 * live id holding 0 from an absent id through {@code containsKey}.
 */
class DirectGlQueryTargetsPrimitiveContractTest {

    private static final int GL_QUERY_RESULT = 0x8866;
    private static final int GL_QUERY_RESULT_AVAILABLE = 0x8867;
    private static final int GL_SAMPLES_PASSED = 0x8914;
    private static final int GL_ANY_SAMPLES_PASSED = 0x8C2F;
    private static final int GL_TIME_ELAPSED = 0x88BF;
    private static final int GL_TIMESTAMP = 0x8E28;

    private static Int2IntOpenHashMap fieldOf(DirectGlStateTracker tracker) throws Exception {
        Field field = DirectGlStateTracker.class.getDeclaredField("queryTargets");
        field.setAccessible(true);
        Object value = field.get(tracker);
        assertTrue(value instanceof Int2IntOpenHashMap,
                "queryTargets must be a primitive int-to-int map, got " + value.getClass());
        return (Int2IntOpenHashMap) value;
    }

    @Test
    void recordIsPrimitiveAndLifecyclePreservesAbsentVsLiveZero() throws Exception {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        Int2IntOpenHashMap targets = fieldOf(tracker);
        assertTrue(targets.isEmpty());

        // Absent: not a query, and its result reads the never-begun 0.
        assertFalse(tracker.isQuery(Integer.MAX_VALUE));
        assertEquals(0, tracker.queryObjectValue(Integer.MAX_VALUE, GL_QUERY_RESULT));
        assertEquals(1, tracker.queryObjectValue(Integer.MAX_VALUE, GL_QUERY_RESULT_AVAILABLE));

        // A generated id is live while holding 0 (never begun): isQuery must
        // answer true even though the stored value equals the absent answer.
        int id = tracker.genQuery();
        assertTrue(targets.containsKey(id));
        assertEquals(0, targets.get(id));
        assertTrue(tracker.isQuery(id));
        assertEquals(0, tracker.queryObjectValue(id, GL_QUERY_RESULT));

        // A samples-passed target shapes the result to the minimal positive 1.
        tracker.beginQuery(GL_SAMPLES_PASSED, id);
        assertEquals(GL_SAMPLES_PASSED, targets.get(id));
        assertEquals(1, tracker.queryObjectValue(id, GL_QUERY_RESULT));

        // Overwriting with a timer target flips the answer back to 0.
        tracker.queryCounter(id, GL_TIMESTAMP);
        assertEquals(GL_TIMESTAMP, targets.get(id));
        assertEquals(0, tracker.queryObjectValue(id, GL_QUERY_RESULT));
        assertEquals(1, targets.size());

        // A lenient begin on a never-minted id records its target too.
        tracker.beginQuery(GL_ANY_SAMPLES_PASSED, 4242);
        assertTrue(tracker.isQuery(4242));
        assertEquals(1, tracker.queryObjectValue(4242, GL_QUERY_RESULT));

        tracker.beginQuery(GL_TIME_ELAPSED, 4242);
        assertEquals(0, tracker.queryObjectValue(4242, GL_QUERY_RESULT));

        // Deletion returns the id to the absent shape.
        tracker.deleteQuery(id);
        assertFalse(tracker.isQuery(id));
        assertFalse(targets.containsKey(id));
        assertEquals(0, tracker.queryObjectValue(id, GL_QUERY_RESULT));
    }
}
