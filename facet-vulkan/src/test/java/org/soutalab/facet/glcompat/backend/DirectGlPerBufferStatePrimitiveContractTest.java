package org.soutalab.facet.glcompat.backend;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * perfnext census #9: the per-draw-buffer state records (indexed blend
 * factors, blend equations and colour masks for buffers beyond 0) were boxed
 * {@code HashMap}s even though every key is a draw-buffer index and the colour
 * mask is a 4-bit value. Each indexed state call and each extended-state fold
 * paid the boxing. The records are now fastutil primitive maps; the semantics
 * that must not move are: keys are only ever recorded for buffers above 0, an
 * unrecorded buffer falls back to buffer 0's live state, a recorded colour
 * mask of 0 (all channels off) is a real record told apart from absence by
 * the key's presence, and the unindexed setters clear every per-buffer record.
 */
class DirectGlPerBufferStatePrimitiveContractTest {

    private static final int ONE = 1;
    private static final int ZERO = 0;
    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int MAX = 0x8008;

    private static Object fieldOf(DirectGlStateTracker tracker, String name) throws Exception {
        Field field = DirectGlStateTracker.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(tracker);
    }

    @Test
    void recordsArePrimitiveMaps() throws Exception {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        assertTrue(fieldOf(tracker, "blendFuncPerBuffer") instanceof Int2ObjectOpenHashMap,
                "blendFuncPerBuffer must be a primitive int-keyed map");
        assertTrue(fieldOf(tracker, "blendEquationPerBuffer") instanceof Int2ObjectOpenHashMap,
                "blendEquationPerBuffer must be a primitive int-keyed map");
        assertTrue(fieldOf(tracker, "colorMaskPerBuffer") instanceof Int2IntOpenHashMap,
                "colorMaskPerBuffer must be a primitive int-to-int map");
    }

    @Test
    void indexedBlendRecordsSurviveAndFallBack() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.blendFuncSeparate(ZERO, ONE, ZERO, ONE);
        tracker.blendEquationSeparate(FUNC_ADD, FUNC_ADD);

        tracker.blendFuncSeparatei(2, ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        tracker.blendEquationSeparatei(2, MAX, FUNC_SUBTRACT);

        assertArrayEquals(new int[]{ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA},
                tracker.blendFuncForBuffer(2));
        assertArrayEquals(new int[]{MAX, FUNC_SUBTRACT}, tracker.blendEquationForBuffer(2));
        // An unrecorded buffer follows buffer 0's live state.
        assertArrayEquals(tracker.blendFuncForBuffer(0), tracker.blendFuncForBuffer(3));
        assertArrayEquals(tracker.blendEquationForBuffer(0), tracker.blendEquationForBuffer(3));

        // Buffer 0 and negative indices never create a record.
        tracker.blendFuncSeparatei(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendFuncSeparatei(-1, ONE, ONE, ONE, ONE);
        assertArrayEquals(new int[]{ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA},
                tracker.blendFuncForBuffer(2));

        // The unindexed form ends every per-buffer deviation.
        tracker.blendFunc(ONE, ZERO);
        assertArrayEquals(tracker.blendFuncForBuffer(0), tracker.blendFuncForBuffer(2));
        tracker.blendEquation(FUNC_ADD);
        assertArrayEquals(tracker.blendEquationForBuffer(0), tracker.blendEquationForBuffer(2));
    }

    @Test
    void recordedZeroColourMaskIsNotAbsence() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        // Buffer 0 defaults to all channels on; an unrecorded buffer follows it.
        assertEquals(0xF, tracker.colorMaskForBuffer(1));

        // All channels off is a real record and must answer 0, not the fallback.
        tracker.colorMaski(1, false, false, false, false);
        assertEquals(0, tracker.colorMaskForBuffer(1));
        assertEquals(0xF, tracker.colorMaskForBuffer(2));

        tracker.colorMaski(2, true, false, true, false);
        assertEquals(0x5, tracker.colorMaskForBuffer(2));

        // The unindexed form clears the per-buffer records.
        tracker.colorMask(true, true, true, true);
        assertEquals(0xF, tracker.colorMaskForBuffer(1));
        assertEquals(0xF, tracker.colorMaskForBuffer(2));
    }
}
