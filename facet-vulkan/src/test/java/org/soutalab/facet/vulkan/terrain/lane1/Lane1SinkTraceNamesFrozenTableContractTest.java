package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code Lane1SinkTrace.GUARD_NAMES} labels each guard counter in the
 * per-frame sink line, parallel to the {@code GUARD_*} index constants, and
 * {@code LAYER_NAMES} labels each layer in that line and in the cumulative
 * summary, parallel to the layer indices the notes take. As bare arrays any
 * holder of a reference could rename or reorder a label, filing a counted
 * guard or layer under another seat's name; frozen as {@code List.of}
 * tables they keep the same names in the same order and refuse writes.
 */
class Lane1SinkTraceNamesFrozenTableContractTest {

    @Test
    void guardNamesKeepGuardIndexOrder() throws Exception {
        List<?> names = table("GUARD_NAMES");
        assertEquals(List.of("guardCmd", "guardStall", "guardTarget", "guardPass",
                "guardNotRecording", "guardViews"), names);
        assertEquals("guardCmd", names.get(Lane1SinkTrace.GUARD_CMD));
        assertEquals("guardStall", names.get(Lane1SinkTrace.GUARD_STALL));
        assertEquals("guardTarget", names.get(Lane1SinkTrace.GUARD_TARGET));
        assertEquals("guardPass", names.get(Lane1SinkTrace.GUARD_PASS));
        assertEquals("guardNotRecording", names.get(Lane1SinkTrace.GUARD_NOT_RECORDING));
        assertEquals("guardViews", names.get(Lane1SinkTrace.GUARD_VIEWS));
    }

    @Test
    void layerNamesKeepLayerIndexOrder() throws Exception {
        List<?> names = table("LAYER_NAMES");
        assertEquals(List.of("SOLID", "CUTOUT", "TRANSLUCENT"), names);
        String line = Lane1SinkTrace.formatFrameLine(7L, 2);
        assertTrue(line.contains("layer=TRANSLUCENT"), line);
        assertTrue(line.contains("guardCmd=0"), line);
        assertTrue(line.contains("guardViews=0"), line);
    }

    @Test
    void namesRefuseWrites() throws Exception {
        assertFrozen(table("GUARD_NAMES"));
        assertFrozen(table("LAYER_NAMES"));
        assertEquals("guardCmd", table("GUARD_NAMES").get(0),
                "a refused write must leave the guard labels intact");
        assertEquals("SOLID", table("LAYER_NAMES").get(0),
                "a refused write must leave the layer labels intact");
    }

    private static List<?> table(String name) throws Exception {
        Field field = Lane1SinkTrace.class.getDeclaredField(name);
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError(name + " is not a frozen list: " + value);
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
