package org.soutalab.facet.impl.profile;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The frame-tail part name table is frozen: each index is the
 * {@code tailRows} column {@code noteTail} fills (loop, tick, render,
 * display, blit, sync, scheduled, wrapper, toast, fmlTick) and the
 * frame-tail summaries print by that index, so a writable array would let
 * any holder of the reference rename a column and mislabel which loop
 * part the split measured. The table is an unmodifiable list with the
 * same names in the same column order.
 */
class GameLoopTimingFrozenTailPartsContractTest {

    @Test
    void tailPartsAreFrozenInColumnOrder() throws Exception {
        List<?> names = table("TAIL_PARTS");
        assertEquals(List.of("loop", "tick", "render", "display", "blit", "sync",
                "scheduled", "wrapper", "toast", "fmlTick"), names);
        assertEquals(10, names.size(), "one name per tailRows column 0-9");
        assertEquals("loop", names.get(0));
        assertEquals("scheduled", names.get(6));
        assertEquals("fmlTick", names.get(9));
        assertFrozen(names);
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = GameLoopTiming.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError(fieldName + " is not a frozen list: " + value);
        }
        return list;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
