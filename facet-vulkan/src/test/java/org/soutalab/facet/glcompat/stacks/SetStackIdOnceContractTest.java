package org.soutalab.facet.glcompat.stacks;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.vulkan.TestInstances;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code setStackId} is the construction-time id assignment for stacks
 * built without one. {@code GLContextState.init()} then keys
 * {@code stackById}/{@code depthsById}/{@code restoreBitById} by that
 * id, attribute pops resolve modified ids through those tables, and
 * {@code beforeModify} registers modifications under the live
 * {@code stackId()}. A second, late, or negative assignment splits the
 * tables (or stores the allocator's no-context sentinel as an id), so
 * every route other than the first assignment on a fresh, unregistered,
 * unclaimed stack must refuse with id, owner, and claimed slots
 * unmoved.
 */
class SetStackIdOnceContractTest {

    /** Minimal stack: one int value, slots captured/restored by index. */
    private static final class Probe implements CowStateStack<Probe> {
        private final CowDepths cow = new CowDepths();
        private final int[] saved = new int[4];
        private int value;

        Probe() {
        }

        /** Simulates the constructor-assigned id route (cow.id set directly). */
        Probe(int constructorId) {
            cow.id = constructorId;
        }

        @Override
        public CowDepths cowDepths() {
            return cow;
        }

        @Override
        public void captureSlot(int slot) {
            saved[slot] = value;
        }

        @Override
        public void restoreSlot(int slot) {
            value = saved[slot];
        }

        @Override
        public boolean slotChanged(int slot) {
            return value != saved[slot];
        }
    }

    @Test
    void firstAssignmentOnFreshStackSetsIdIncludingZero() {
        Probe zero = new Probe();
        assertEquals(-1, zero.stackId());
        zero.setStackId(0);
        assertEquals(0, zero.stackId());

        Probe probe = new Probe();
        probe.setStackId(41);
        assertEquals(41, probe.stackId());
    }

    @Test
    void secondAssignmentIsRefusedAndMovesNothing() {
        Probe probe = new Probe();
        probe.setStackId(41);
        assertThrows(IllegalStateException.class, () -> probe.setStackId(42));
        assertEquals(41, probe.stackId());
        // Even re-assigning the same id is a second assignment.
        assertThrows(IllegalStateException.class, () -> probe.setStackId(41));
        assertEquals(41, probe.stackId());
    }

    @Test
    void constructorAssignedIdCannotBeOverwritten() {
        Probe probe = new Probe(7);
        assertThrows(IllegalStateException.class, () -> probe.setStackId(8));
        assertEquals(7, probe.stackId());
    }

    @Test
    void negativeIdIsRefusedAndFreshStackStaysAssignable() {
        Probe probe = new Probe();
        assertThrows(IllegalArgumentException.class, () -> probe.setStackId(-1));
        assertEquals(-1, probe.stackId());
        assertThrows(IllegalArgumentException.class, () -> probe.setStackId(-4096));
        assertEquals(-1, probe.stackId());
        // The refusals consumed nothing: the real assignment still lands.
        probe.setStackId(3);
        assertEquals(3, probe.stackId());
        // Input validation wins over the already-assigned state, and the
        // assigned id still does not move.
        assertThrows(IllegalArgumentException.class, () -> probe.setStackId(-1));
        assertEquals(3, probe.stackId());
    }

    @Test
    void assignmentAfterRegistrationIsRefusedAndMovesNothing() throws Exception {
        GLContextState owner = TestInstances.allocate(GLContextState.class);
        Probe probe = new Probe();
        probe.cowDepths().owner = owner;
        assertThrows(IllegalStateException.class, () -> probe.setStackId(5));
        assertEquals(-1, probe.stackId());
        assertSame(owner, probe.cowDepths().owner);
    }

    @Test
    void assignmentAfterSlotClaimedIsRefusedAndPopStillRestores() {
        Probe probe = new Probe();
        probe.value = 11;
        probe.push();
        probe.value = 22;
        assertThrows(IllegalStateException.class, () -> probe.setStackId(5));
        assertEquals(-1, probe.stackId());
        probe.pop();
        assertEquals(11, probe.value);
    }
}
