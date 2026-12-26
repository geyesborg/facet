package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link CemState}'s constructor is the freeze point for the per-entity
 * part table: {@code partCount} and the flat {@code initialValues} array
 * must describe the same parts, and the smoother the {@code smooth()}
 * evaluations read must exist. The length check multiplied in
 * {@code int}, so a huge {@code partCount} wrapped to a small length
 * (357913942 * 12 wraps to 8) and an 8-float array froze a state
 * claiming hundreds of millions of parts; a null smoother froze a state
 * that only fails when a {@code smooth()} expression evaluates. Both are
 * now refused at construction, like the sibling {@code Colormap} cover
 * check that already compares in {@code long}.
 */
class CemStateConstructorContractTest {

    @Test
    void overflowingPartCountIsRefused() {
        // 357913942 * 12 = 4294967304, which wraps to 8 in int.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new CemState(357913942, new float[8], new CemSmoother()));
        assertTrue(e.getMessage().contains("partCount"), e.getMessage());
        // A part count whose true length no array can hold is refused too.
        assertThrows(IllegalArgumentException.class,
                () -> new CemState(Integer.MAX_VALUE, new float[0], new CemSmoother()));
    }

    @Test
    void nullSmootherIsRefused() {
        assertThrows(NullPointerException.class,
                () -> new CemState(1, new float[12], null));
        assertThrows(NullPointerException.class,
                () -> new CemState(0, new float[0], null));
    }

    @Test
    void mismatchedAndNegativeShapesStayRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new CemState(-1, new float[0], new CemSmoother()));
        assertThrows(IllegalArgumentException.class,
                () -> new CemState(2, new float[12], new CemSmoother()));
        assertThrows(IllegalArgumentException.class,
                () -> new CemState(1, null, new CemSmoother()));
    }

    @Test
    void wellFormedStateIsUnchanged() {
        float[] initial = new float[24];
        initial[0] = 1.5f;
        initial[12 + CemVariableType.SZ.ordinal()] = 2.5f;
        CemSmoother smoother = new CemSmoother();
        CemState state = new CemState(2, initial, smoother);
        assertEquals(2, state.partCount());
        assertEquals(1.5f, state.get(0, CemVariableType.TX));
        assertEquals(2.5f, state.get(1, CemVariableType.SZ));
        assertNotNull(state.smoother());
        // The constructor snapshots: mutating the caller's array after
        // construction does not move the frozen initial values.
        initial[0] = 9f;
        assertEquals(1.5f, state.get(0, CemVariableType.TX));
        state.set(0, CemVariableType.TX, 3f);
        assertEquals(3f, state.get(0, CemVariableType.TX));
        // An empty program's state stays legal.
        assertEquals(0, new CemState(0, new float[0], new CemSmoother()).partCount());
    }
}
