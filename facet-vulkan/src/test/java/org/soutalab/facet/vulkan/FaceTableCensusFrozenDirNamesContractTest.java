package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The census direction name table is frozen: each index is the
 * TerrainDirs direction {@code summary()} labels a watched face's
 * per-direction texture and packed cell by (down, up, north, south,
 * west, east), so a writable array would let any holder of the
 * reference rename a direction and mislabel which face's baked cell
 * the census reported. The table is an unmodifiable list with the
 * same names in the same direction order.
 */
class FaceTableCensusFrozenDirNamesContractTest {

    @Test
    void dirNamesAreFrozenInDirectionOrder() throws Exception {
        List<?> names = table("DIR_NAMES");
        assertEquals(List.of("down", "up", "north", "south", "west", "east"), names);
        assertEquals(6, names.size(), "one name per direction 0-5");
        assertEquals("down", names.get(0));
        assertEquals("north", names.get(2));
        assertEquals("east", names.get(5));
        assertFrozen(names);
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = FaceTableCensus.class.getDeclaredField(fieldName);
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
