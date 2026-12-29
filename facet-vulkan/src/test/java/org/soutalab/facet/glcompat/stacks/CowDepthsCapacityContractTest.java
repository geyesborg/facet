package org.soutalab.facet.glcompat.stacks;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The copy-on-write slot table holds one entry per attrib level
 * (MAX_ATTRIB_STACK_DEPTH, pinned as the literal 32 here so the test does
 * not derive its bound from the table it checks), and both claim routes
 * share it: the depth claim behind {@code beforeModify} and the
 * unconditional claim behind {@code push()}. A claim past the table used
 * to write off the end of the array and surface as
 * {@link ArrayIndexOutOfBoundsException}; it must instead refuse with
 * {@link IllegalStateException}, the shape the neighbouring attrib-stack
 * bounds use, and move no slot or pointer.
 *
 * <p>Each test builds its own {@link CowDepths}, so no process-wide state
 * is touched and nothing needs restoring.
 */
class CowDepthsCapacityContractTest {

    private static final int CAPACITY = 32;

    @Test
    void depthClaimPastCapacityIsRefusedAndMovesNothing() {
        CowDepths depths = new CowDepths();
        for (int depth = 1; depth <= CAPACITY; depth++) {
            assertEquals(depth - 1, depths.claim(depth));
        }
        assertEquals(CAPACITY - 1, depths.top());
        assertTrue(depths.claimedAt(CAPACITY));

        assertThrows(IllegalStateException.class, () -> depths.claim(CAPACITY + 1));

        // The refusal moved nothing: the top claim is still the last legal
        // one, and popping it frees exactly one slot for a fresh claim.
        assertEquals(CAPACITY - 1, depths.top());
        assertTrue(depths.claimedAt(CAPACITY));
        assertEquals(CAPACITY - 1, depths.pop());
        assertEquals(CAPACITY - 1, depths.claim(CAPACITY));
        assertTrue(depths.claimedAt(CAPACITY));
    }

    @Test
    void unconditionalClaimPastCapacityIsRefusedAndMovesNothing() {
        CowDepths depths = new CowDepths();
        for (int slot = 0; slot < CAPACITY; slot++) {
            assertEquals(slot, depths.claimUnconditional());
        }
        assertEquals(CAPACITY - 1, depths.top());

        assertThrows(IllegalStateException.class, depths::claimUnconditional);

        assertEquals(CAPACITY - 1, depths.top());
        assertFalse(depths.isEmpty());
        assertEquals(CAPACITY - 1, depths.pop());
        assertEquals(CAPACITY - 1, depths.claimUnconditional());
    }

    @Test
    void mixedClaimRoutesShareTheOneCapacity() {
        CowDepths depths = new CowDepths();
        // Half the table through each route: neither route alone reaches
        // the bound, together they fill it exactly.
        for (int depth = 1; depth <= CAPACITY / 2; depth++) {
            assertEquals(depth - 1, depths.claim(depth));
        }
        for (int slot = CAPACITY / 2; slot < CAPACITY; slot++) {
            assertEquals(slot, depths.claimUnconditional());
        }

        assertThrows(IllegalStateException.class, () -> depths.claim(1));
        assertThrows(IllegalStateException.class, depths::claimUnconditional);
        assertEquals(CAPACITY - 1, depths.top());
    }

    @Test
    void claimsWithinCapacityKeepTheirSlotsAndDepths() {
        CowDepths depths = new CowDepths();
        assertTrue(depths.isEmpty());
        assertEquals(-1, depths.top());
        assertEquals(0, depths.claim(1));
        assertEquals(1, depths.claimUnconditional());
        assertEquals(2, depths.claim(2));
        assertTrue(depths.claimedAt(2));
        assertFalse(depths.claimedAt(1));
        assertEquals(2, depths.pop());
        assertEquals(1, depths.top());
        assertEquals(1, depths.pop());
        assertEquals(0, depths.pop());
        assertTrue(depths.isEmpty());
        assertEquals(-1, depths.pop());
    }
}
