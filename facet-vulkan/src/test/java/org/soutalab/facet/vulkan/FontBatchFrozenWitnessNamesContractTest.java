package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The font witness name table is frozen: each index is the slot
 * {@code facet$noteWitnessMismatch} counts a closed run into (key, the alpha
 * pair, texture, colour, scissor, target, then the two matrices) and
 * {@code facet$fontWitnessSummary} prints the census by that index, so a
 * writable array would let any holder of the reference rename a slot and
 * mislabel which comparison closed the run. The table is an unmodifiable
 * list with the same names in the same slot order.
 */
class FontBatchFrozenWitnessNamesContractTest {

    @Test
    void witnessNamesAreFrozenInSlotOrder() throws Exception {
        List<?> names = table("WITNESS_NAMES");
        assertEquals(List.of("key", "alphaRef", "alphaFunc", "texture", "colour",
                "scissor", "target", "projection", "modelView"), names);
        assertEquals(9, names.size(), "one name per witness slot 0-8");
        assertEquals("key", names.get(0));
        assertEquals("colour", names.get(4));
        assertEquals("modelView", names.get(8));
        assertFrozen(names);
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = FontBatch.class.getDeclaredField(fieldName);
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
