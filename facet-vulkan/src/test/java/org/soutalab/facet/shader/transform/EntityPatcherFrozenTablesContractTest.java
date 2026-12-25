package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The entity-id tables are frozen: {@code ID_NAMES} lists the id uniforms the
 * patcher localizes and {@code ID_COMPONENTS} names the {@code iris_entityInfo}
 * component at the same index, which is the pairing the assignment builder
 * reads, so a writable array would let any holder of the reference point an id
 * name at another id's component. Both tables are unmodifiable lists with the
 * same members in the same order, and {@code currentRenderedItemId} stays out
 * of the name set (it is owned by the per-draw record, not this patcher).
 */
class EntityPatcherFrozenTablesContractTest {

    @Test
    void idNamesAreFrozenInOrder() throws Exception {
        List<?> names = table("ID_NAMES");
        assertEquals(List.of("entityId", "blockEntityId"), names);
        assertFrozen(names);
        assertFalse(names.contains("currentRenderedItemId"),
                "the rendered-item id stays owned by the per-draw record");
    }

    @Test
    void idComponentsAreFrozenAlignedWithNames() throws Exception {
        List<?> names = table("ID_NAMES");
        List<?> components = table("ID_COMPONENTS");
        assertEquals(List.of(".x", ".y"), components);
        assertFrozen(components);
        assertEquals(names.size(), components.size(),
                "every id name has exactly one aligned component");
        assertEquals(".x", components.get(names.indexOf("entityId")));
        assertEquals(".y", components.get(names.indexOf("blockEntityId")));
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = EntityPatcher.class.getDeclaredField(fieldName);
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
