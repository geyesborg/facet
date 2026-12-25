package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code FramePassTimings.WINDOW_TRIGGER_NAMES} labels each accept-flush
 * window counter in the census line, parallel to the {@code WINDOW_TRIGGER_*}
 * index constants. As a bare array any holder of a reference could rename or
 * reorder a label, filing a counted window under another trigger's name;
 * frozen as a {@code List.of} table it keeps the same names in the same
 * order and refuses writes.
 */
class FramePassTimingsWindowTriggerNamesFrozenTableContractTest {

    @Test
    void triggerNamesKeepTriggerIndexOrder() throws Exception {
        List<?> names = table();
        assertEquals(List.of("size", "order", "frameEnd", "glDraw"), names);
        assertEquals("size", names.get(FramePassTimings.WINDOW_TRIGGER_SIZE));
        assertEquals("order", names.get(FramePassTimings.WINDOW_TRIGGER_ORDER));
        assertEquals("frameEnd", names.get(FramePassTimings.WINDOW_TRIGGER_FRAME_END));
        assertEquals("glDraw", names.get(FramePassTimings.WINDOW_TRIGGER_GL_DRAW));
    }

    @Test
    void triggerNamesRefuseWrites() throws Exception {
        List<?> names = table();
        assertFrozen(names);
        assertEquals("size", names.get(0),
                "a refused write must leave the trigger labels intact");
        assertEquals(4, names.size(),
                "a refused write must leave the trigger count intact");
    }

    private static List<?> table() throws Exception {
        Field field = FramePassTimings.class.getDeclaredField("WINDOW_TRIGGER_NAMES");
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError("WINDOW_TRIGGER_NAMES is not a frozen list: " + value);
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
