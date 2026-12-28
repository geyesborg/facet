package org.soutalab.facet.glcompat.backend;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * perfnext5: the pixel-store record was a boxed {@code HashMap<Integer, Integer>}
 * even though every key is a GL pname (all far outside the Integer cache) and
 * every value a plain int. Its readers sit on the texture-upload path
 * ({@code DirectGlResourceStore.unpackRows} / {@code unpackVolume} read four to
 * five entries per upload) and on the glGet answer path, so each record and
 * each read paid two boxings. The record is now a primitive
 * {@link Int2IntOpenHashMap}; the one semantic that must not move is the
 * absent-vs-recorded distinction on the answer path: an unrecorded alignment
 * answers GL's initial 4, while a recorded legal value answers that value.
 * Illegal values are refused with GL_INVALID_VALUE and never recorded.
 */
class DirectGlPixelStorePrimitiveContractTest {

    private static final int GL_PACK_ALIGNMENT = 0x0D05;
    private static final int GL_UNPACK_ALIGNMENT = 0x0CF5;
    private static final int GL_UNPACK_ROW_LENGTH = 0x0CF2;

    private static Int2IntOpenHashMap fieldOf(DirectGlStateTracker tracker) throws Exception {
        Field field = DirectGlStateTracker.class.getDeclaredField("pixelStore");
        field.setAccessible(true);
        Object value = field.get(tracker);
        assertTrue(value instanceof Int2IntOpenHashMap,
                "pixelStore must be a primitive int-to-int map, got " + value.getClass());
        return (Int2IntOpenHashMap) value;
    }

    @Test
    void recordIsPrimitiveAndAnswersPreserveAbsentVsRecorded() throws Exception {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        Int2IntOpenHashMap store = fieldOf(tracker);
        assertTrue(store.isEmpty());

        // Absent: GL initial values answer (alignments 4, the rest 0).
        assertEquals(4, tracker.getInteger(GL_PACK_ALIGNMENT));
        assertEquals(4, tracker.getInteger(GL_UNPACK_ALIGNMENT));
        assertEquals(0, tracker.getInteger(GL_UNPACK_ROW_LENGTH));
        assertFalse(store.containsKey(GL_PACK_ALIGNMENT));

        // A recorded legal alignment is a real record, not the initial default.
        tracker.pixelStorei(GL_PACK_ALIGNMENT, 8);
        assertTrue(store.containsKey(GL_PACK_ALIGNMENT));
        assertEquals(8, tracker.getInteger(GL_PACK_ALIGNMENT),
                "a recorded alignment answers instead of the initial 4");
        tracker.pixelStorei(GL_PACK_ALIGNMENT, 0);
        assertEquals(8, store.get(GL_PACK_ALIGNMENT));
        assertEquals(8, tracker.getInteger(GL_PACK_ALIGNMENT),
                "an illegal 0 must not overwrite the recorded alignment");

        tracker.pixelStorei(GL_UNPACK_ROW_LENGTH, 64);
        assertEquals(64, tracker.getInteger(GL_UNPACK_ROW_LENGTH));
        assertEquals(64, store.get(GL_UNPACK_ROW_LENGTH));

        // Overwrite keeps the latest value, still primitive.
        tracker.pixelStorei(GL_UNPACK_ROW_LENGTH, 7);
        assertEquals(7, store.get(GL_UNPACK_ROW_LENGTH));
        assertEquals(2, store.size());
    }
}
