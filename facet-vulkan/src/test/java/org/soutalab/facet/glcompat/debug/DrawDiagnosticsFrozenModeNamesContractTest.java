package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The draw-mode name table is frozen: the index is the GL primitive
 * mode itself (GL_POINTS 0 through GL_POLYGON 9), so a writable array
 * would let any holder of the reference rename a mode and mislabel
 * which primitive a bounded draw log reported. The table is an
 * unmodifiable list with the same names in GL mode order, and
 * {@code modeName} still resolves every in-range mode by that index
 * and falls back to hex outside it.
 */
class DrawDiagnosticsFrozenModeNamesContractTest {

    @Test
    void modeNamesAreFrozenInGlModeOrder() throws Exception {
        List<?> names = table("MODE_NAMES");
        assertEquals(List.of("POINTS", "LINES", "LINE_LOOP", "LINE_STRIP", "TRIANGLES",
                "TRIANGLE_STRIP", "TRIANGLE_FAN", "QUADS", "QUAD_STRIP", "POLYGON"), names);
        assertEquals(10, names.size(), "one name per GL mode 0-9");
        assertEquals("POINTS", names.get(0));
        assertEquals("TRIANGLES", names.get(4));
        assertEquals("POLYGON", names.get(9));
        assertFrozen(names);
    }

    @Test
    void modeNameResolvesByGlModeIndex() throws Exception {
        Method modeName = DrawDiagnostics.class.getDeclaredMethod("modeName", int.class);
        modeName.setAccessible(true);
        assertEquals("POINTS", modeName.invoke(null, 0));
        assertEquals("LINES", modeName.invoke(null, 1));
        assertEquals("TRIANGLE_FAN", modeName.invoke(null, 6));
        assertEquals("QUADS", modeName.invoke(null, 7));
        assertEquals("POLYGON", modeName.invoke(null, 9));
        assertEquals("0xa", modeName.invoke(null, 10), "above GL_POLYGON stays hex");
        assertEquals("0xffffffff", modeName.invoke(null, -1), "below GL_POINTS stays hex");
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = DrawDiagnostics.class.getDeclaredField(fieldName);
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
