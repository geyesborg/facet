package org.soutalab.facet.glcompat.states;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.ARBImaging;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The matrix-mode tables are frozen: {@code MODES} lists the accepted modes and
 * {@code MATRIX_QUERIES} names the query token at the same index, which is the
 * pairing {@link MatrixMode#getMatrix} reads, so a writable array would let any
 * holder of the reference misalign a mode with another mode's query. Both tables
 * are unmodifiable lists with the same members in the same order, and
 * {@code getMatrix} answers through them unchanged.
 */
class MatrixModeFrozenTablesContractTest {

    @Test
    void modesAreFrozenInOrder() throws Exception {
        List<?> modes = table("MODES");
        assertEquals(List.of(
                GL11.GL_MODELVIEW, GL11.GL_PROJECTION, GL11.GL_TEXTURE, GL11.GL_COLOR), modes);
        assertFrozen(modes);
    }

    @Test
    void queriesAreFrozenAlignedWithModes() throws Exception {
        List<?> queries = table("MATRIX_QUERIES");
        assertEquals(List.of(
                GL11.GL_MODELVIEW_MATRIX, GL11.GL_PROJECTION_MATRIX,
                GL11.GL_TEXTURE_MATRIX, ARBImaging.GL_COLOR_MATRIX), queries);
        assertFrozen(queries);

        MatrixMode state = new MatrixMode();
        int[] modes = {GL11.GL_MODELVIEW, GL11.GL_PROJECTION, GL11.GL_TEXTURE, GL11.GL_COLOR};
        for (int i = 0; i < modes.length; i++) {
            state.mode = modes[i];
            assertEquals(queries.get(i), state.getMatrix(),
                    "mode at index " + i + " resolves to its aligned query");
        }
        state.mode = -1;
        assertEquals(GL11.GL_MODELVIEW_MATRIX, state.getMatrix(),
                "an unknown mode still falls back to GL_MODELVIEW_MATRIX");
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = MatrixMode.class.getDeclaredField(fieldName);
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
