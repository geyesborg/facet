package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CompatProgramUniformStatesContractTest {

    @Test
    void relinkRetiresTheCachedStateAndRejectsItsEpoch() {
        CompatProgramUniformStates states = new CompatProgramUniformStates();
        int program = 17;
        int[] locations = {-1, 0};

        assertNull(states.get(program));
        long firstEpoch = states.invalidate(program);
        assertFalse(states.storeLinkedProgram(program, firstEpoch, new int[]{-1, -1}));
        assertFalse(states.storeLinkedProgram(program, firstEpoch, new int[0]));
        assertFalse(states.contains(program));
        assertTrue(states.storeLinkedProgram(program, firstEpoch, locations));

        CompatProgramUniformState first = states.get(program);
        assertSame(locations, first.getLocations());
        assertSame(first, states.get(program));
        assertTrue(first.needsModelViewUpload(0));
        first.markModelViewUploaded(0);
        assertFalse(first.needsModelViewUpload(0));
        assertTrue(first.needsProjectionUpload(0));

        long nextEpoch = states.invalidate(program);
        assertNotEquals(firstEpoch, nextEpoch);
        assertFalse(first.isValid());
        assertFalse(first.needsModelViewUpload(0));
        first.markModelViewUploaded(1);
        first.markProjectionUploaded(0);
        assertTrue(first.needsModelViewUpload(1));
        assertTrue(first.needsProjectionUpload(0));
        assertFalse(states.contains(program));
        assertNull(states.get(program));
        assertFalse(states.storeLinkedProgram(program, firstEpoch, locations));
        assertTrue(states.storeLinkedProgram(program, nextEpoch, locations));

        CompatProgramUniformState second = states.get(program);
        assertNotSame(first, second);
        assertTrue(second.isValid());
        assertTrue(second.needsModelViewUpload(0));
        assertTrue(states.contains(program));

        assertFalse(states.storeLinkedProgram(program, nextEpoch, new int[]{-1}));
        assertSame(second, states.get(program));
        assertTrue(states.storeLinkedProgram(program, nextEpoch, locations));
        assertNotSame(second, states.get(program));
        assertTrue(second.isValid());
    }

    @Test
    void aWrappedProbeChainSurvivesDeletionAndGrowth() {
        CompatProgramUniformStates states = new CompatProgramUniformStates();
        // These keys start probing in the final slot of the initial table.
        int[] colliding = {32, 33, 66, 67};
        int[] locations = {3};
        long[] epochs = new long[colliding.length];
        for (int i = 0; i < colliding.length; i++) {
            epochs[i] = states.invalidate(colliding[i]);
            assertTrue(states.storeLinkedProgram(colliding[i], epochs[i], locations));
        }
        CompatProgramUniformState neighbour = states.get(33);
        long retiredEpoch = states.invalidate(32);
        assertSame(neighbour, states.get(33));
        assertNull(states.get(32));
        assertSame(locations, states.get(67).getLocations());

        int[] zeroLocations = {-2};
        assertTrue(states.storeLinkedProgram(0, 0, zeroLocations));
        assertSame(zeroLocations, states.get(0).getLocations());
        for (int program = 100; program < 228; program++) {
            long epoch = states.invalidate(program);
            assertTrue(states.storeLinkedProgram(program, epoch, locations));
        }

        assertSame(zeroLocations, states.get(0).getLocations());
        assertSame(neighbour, states.get(33));
        assertFalse(states.storeLinkedProgram(32, epochs[0], locations));
        assertTrue(states.storeLinkedProgram(32, retiredEpoch, locations));
        for (int program = 100; program < 228; program++) {
            assertSame(locations, states.get(program).getLocations());
        }
        for (int i = 1; i < colliding.length; i++) {
            assertTrue(states.storeLinkedProgram(colliding[i], epochs[i], locations));
        }
    }
}
