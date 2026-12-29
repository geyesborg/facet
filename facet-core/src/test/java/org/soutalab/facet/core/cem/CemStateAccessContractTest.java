package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link CemState}'s accessors index the frozen part table as
 * {@code partIndex * 12 + var.ordinal()}. That multiplication wraps in
 * {@code int} for a huge part index (357913942 * 12 wraps to 8), so an
 * unchecked {@code get}/{@code set} aliased a slot of another part and
 * {@code localMatrix} read across two parts, instead of refusing the
 * index the way {@code CemProgram.worldMatrix} already does. The
 * constructor freeze (see {@link CemStateConstructorContractTest}) is
 * only half the contract if the accessors can still walk off the table
 * or into the wrong part.
 */
class CemStateAccessContractTest {

    /** 357913942 * 12 = 4294967304, which wraps to 8 in int. */
    private static final int WRAPPING_INDEX = 357913942;

    private static CemState twoParts() {
        float[] initial = new float[24];
        for (int i = 0; i < initial.length; i++) {
            initial[i] = i + 1;
        }
        // Scales stay 1 so a localMatrix that does read is well-formed.
        initial[CemVariableType.SX.ordinal()] = 1f;
        initial[CemVariableType.SY.ordinal()] = 1f;
        initial[CemVariableType.SZ.ordinal()] = 1f;
        initial[12 + CemVariableType.SX.ordinal()] = 1f;
        initial[12 + CemVariableType.SY.ordinal()] = 1f;
        initial[12 + CemVariableType.SZ.ordinal()] = 1f;
        return new CemState(2, initial, new CemSmoother());
    }

    @Test
    void wrappingIndexDoesNotAliasAnotherPart() {
        CemState state = twoParts();
        // Slot 8 is part 0's OZ: the value an unchecked get returned and
        // an unchecked set overwrote for this index.
        float aliased = state.get(0, CemVariableType.OZ);
        IndexOutOfBoundsException get = assertThrows(IndexOutOfBoundsException.class,
                () -> state.get(WRAPPING_INDEX, CemVariableType.TX));
        assertTrue(get.getMessage().contains("Invalid partIndex"), get.getMessage());
        IndexOutOfBoundsException set = assertThrows(IndexOutOfBoundsException.class,
                () -> state.set(WRAPPING_INDEX, CemVariableType.TX, 99f));
        assertTrue(set.getMessage().contains("Invalid partIndex"), set.getMessage());
        assertEquals(aliased, state.get(0, CemVariableType.OZ));
        IndexOutOfBoundsException matrix = assertThrows(IndexOutOfBoundsException.class,
                () -> state.localMatrix(WRAPPING_INDEX, 1f));
        assertTrue(matrix.getMessage().contains("Invalid partIndex"), matrix.getMessage());
    }

    @Test
    void outOfRangeIndicesAreRefusedAndMoveNothing() {
        CemState state = twoParts();
        for (int bad : new int[] {-1, 2, Integer.MAX_VALUE}) {
            IndexOutOfBoundsException e = assertThrows(IndexOutOfBoundsException.class,
                    () -> state.set(bad, CemVariableType.TX, 99f));
            assertTrue(e.getMessage().contains("Invalid partIndex"), e.getMessage());
            assertThrows(IndexOutOfBoundsException.class,
                    () -> state.get(bad, CemVariableType.TX));
            assertThrows(IndexOutOfBoundsException.class,
                    () -> state.localMatrix(bad, 1f));
        }
        assertEquals(1f, state.get(0, CemVariableType.TX));
        assertEquals(13f, state.get(1, CemVariableType.TX));
        // An empty program's state has no valid index at all.
        CemState empty = new CemState(0, new float[0], new CemSmoother());
        assertThrows(IndexOutOfBoundsException.class,
                () -> empty.get(0, CemVariableType.TX));
    }

    @Test
    void nullVariableIsRefusedBeforeTouchingAValue() {
        CemState state = twoParts();
        NullPointerException get = assertThrows(NullPointerException.class,
                () -> state.get(0, null));
        assertEquals("var", get.getMessage());
        NullPointerException set = assertThrows(NullPointerException.class,
                () -> state.set(0, null, 99f));
        assertEquals("var", set.getMessage());
        assertEquals(1f, state.get(0, CemVariableType.TX));
        // Index refusal takes precedence when both inputs are bad.
        assertThrows(IndexOutOfBoundsException.class,
                () -> state.get(WRAPPING_INDEX, null));
    }

    @Test
    void validAccessIsUnchanged() {
        CemState state = twoParts();
        assertEquals(1f, state.get(0, CemVariableType.TX));
        assertEquals(1f, state.get(1, CemVariableType.SZ));
        state.set(1, CemVariableType.TX, 3f);
        assertEquals(3f, state.get(1, CemVariableType.TX));
        assertEquals(1f, state.get(0, CemVariableType.TX));
        assertNotNull(state.localMatrix(0, 1f));
        assertNotNull(state.localMatrix(1, 1f));
    }
}
