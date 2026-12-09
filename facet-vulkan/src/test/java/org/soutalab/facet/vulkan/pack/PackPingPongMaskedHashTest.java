package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The compiled graph's phase key (H3 cap revision, q-0978):
 * {@code PingPongState.maskedStateHash} restricted to a program's C-11
 * read selection. The key replaced the packed-integer flip phase
 * ({@code phaseOf}, removed: its {@code int} shifts silently collided for
 * k &gt; 32), so this test pins the properties the graph's equivalence
 * contract now rests on: within the low word the masked hash IS the
 * parity pattern (lossless, injective), flips of unselected targets never
 * move it, and the spill words past 64 targets fold in under the same
 * selection discipline.
 */
class PackPingPongMaskedHashTest {

    @Test
    void maskedHashIsTheParityPatternWithinTheLowWord() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int[] bits = new int[5];
        long wantedLow = 0L;
        for (int i = 0; i < bits.length; i++) {
            bits[i] = state.register();
            wantedLow |= 1L << bits[i];
        }
        assertEquals(0L, state.maskedStateHash(wantedLow, null));
        state.toggle(bits[1]);
        state.toggle(bits[4]);
        long expected = (1L << bits[1]) | (1L << bits[4]);
        assertEquals(expected, state.maskedStateHash(wantedLow, null),
                "the key is the masked parity pattern itself - nothing is folded away");
        state.toggle(bits[1]);
        assertEquals(1L << bits[4], state.maskedStateHash(wantedLow, null),
                "a second toggle returns the target to its first side");
    }

    @Test
    void maskedHashIsInjectiveOverTheLowWordPatterns() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int[] bits = new int[5];
        long wantedLow = 0L;
        for (int i = 0; i < bits.length; i++) {
            bits[i] = state.register();
            wantedLow |= 1L << bits[i];
        }
        Set<Long> keys = new HashSet<>();
        for (int pattern = 0; pattern < (1 << bits.length); pattern++) {
            for (int j = 0; j < bits.length; j++) {
                boolean want = (pattern & (1 << j)) != 0;
                boolean now = (state.maskedStateHash(wantedLow, null) & (1L << bits[j])) != 0;
                if (want != now) {
                    state.toggle(bits[j]);
                }
            }
            keys.add(state.maskedStateHash(wantedLow, null));
        }
        assertEquals(1 << bits.length, keys.size(),
                "distinct masked parity patterns never share a phase key");
    }

    @Test
    void maskedHashIgnoresUnselectedTargets() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int selected = state.register();
        int unselected = state.register();
        long wantedLow = 1L << selected;
        long before = state.maskedStateHash(wantedLow, null);
        state.toggle(unselected);
        assertEquals(before, state.maskedStateHash(wantedLow, null),
                "flips of targets outside the selection never move the key");
        state.toggle(selected);
        assertNotEquals(before, state.maskedStateHash(wantedLow, null),
                "a flip of a selected target always moves the key");
    }

    @Test
    void maskedHashFoldsTheSpillWordsPast64Targets() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int last = -1;
        for (int i = 0; i < 70; i++) {
            last = state.register();
        }
        assertEquals(69, last);
        // Select only target 69: spill word 0, bit (69 & 63) = 5.
        long[] wantedExtra = {1L << (69 & 63)};
        long before = state.maskedStateHash(0L, wantedExtra);
        state.toggle(68);
        assertEquals(before, state.maskedStateHash(0L, wantedExtra),
                "an unselected spill target never moves the key");
        state.toggle(last);
        assertNotEquals(before, state.maskedStateHash(0L, wantedExtra),
                "a selected spill target's flip moves the key");
    }

    @Test
    void allOnesSelectionEqualsTheStateHash() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        for (int i = 0; i < 70; i++) {
            state.register();
        }
        state.toggle(3);
        state.toggle(69);
        long[] wantedExtra = {~0L};
        assertEquals(state.stateHash(), state.maskedStateHash(~0L, wantedExtra),
                "with an all-ones selection the masked hash is the state hash");
    }
}
