package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The H3 flip phase (NEON-FINALFORM 問4-H3): {@code PingPongState.phaseOf}
 * packs the read-side parities of the selected ping-pong targets in array
 * order - a lossless compression of the masked parity pattern the U-2
 * resolution stamp folds, small enough to index a per-seat variant table
 * directly. The compiled graph keys its pre-bound variants by this phase,
 * so the packing is the equivalence contract's load-bearing half.
 */
class PackPingPongPhaseTest {

    @Test
    void phasePacksParitiesInArrayOrder() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int a = state.register();
        int b = state.register();
        int c = state.register();
        int[] bits = {a, b, c};
        assertEquals(0, state.phaseOf(bits));
        state.toggle(b);
        assertEquals(0b010, state.phaseOf(bits),
                "bit j of the phase is the parity of bits[j]");
        state.toggle(a);
        assertEquals(0b011, state.phaseOf(bits));
        state.toggle(b);
        assertEquals(0b001, state.phaseOf(bits),
                "a second toggle returns the target to its first side");
        state.toggle(c);
        assertEquals(0b101, state.phaseOf(bits));
    }

    @Test
    void phaseIgnoresUnselectedTargets() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int a = state.register();
        int other = state.register();
        state.toggle(other);
        assertEquals(0, state.phaseOf(new int[]{a}),
                "flips of targets outside the selection never move the phase");
    }

    @Test
    void phaseReadsTheSpillWordsPast64Targets() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int last = -1;
        for (int i = 0; i < 70; i++) {
            last = state.register();
        }
        assertEquals(69, last);
        int[] bits = {0, last};
        assertEquals(0, state.phaseOf(bits));
        state.toggle(last);
        assertEquals(0b10, state.phaseOf(bits),
                "targets past bit 63 read their parity from the spill words");
        state.toggle(0);
        assertEquals(0b11, state.phaseOf(bits));
    }

    @Test
    void phaseMatchesTheMaskedParityPattern() {
        // For a state within the low word the masked state hash IS the
        // parity pattern, so each phase bit must equal the pattern bit at
        // the position of the target it packs: the phase loses nothing the
        // U-2 stamp's ping-pong component carried.
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int[] bits = new int[5];
        for (int i = 0; i < bits.length; i++) {
            bits[i] = state.register();
        }
        state.toggle(bits[1]);
        state.toggle(bits[4]);
        long wantedLow = 0L;
        for (int bit : bits) {
            wantedLow |= 1L << bit;
        }
        long pattern = state.maskedStateHash(wantedLow, null);
        int phase = state.phaseOf(bits);
        for (int j = 0; j < bits.length; j++) {
            assertEquals((pattern >>> bits[j]) & 1L, (phase >>> j) & 1,
                    "phase bit " + j + " is the masked pattern's parity at target " + bits[j]);
        }
    }
}
