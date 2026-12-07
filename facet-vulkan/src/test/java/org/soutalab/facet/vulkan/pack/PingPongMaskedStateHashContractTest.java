package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * C-11 contract: the masked ping-pong parity hash used by the U-2 resolution
 * stamp must ignore flips of unselected targets, track flips of selected
 * targets, and agree with the global hash under an all-ones selection.
 */
class PingPongMaskedStateHashContractTest {

    @Test
    void unselectedFlipDoesNotMoveMaskedHash() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int a = state.register();
        int b = state.register();
        long onlyA = 1L << a;
        long before = state.maskedStateHash(onlyA, null);
        state.toggle(b);
        assertEquals(before, state.maskedStateHash(onlyA, null));
        state.toggle(a);
        assertNotEquals(before, state.maskedStateHash(onlyA, null));
        // Toggling the selected target back restores the exact previous value.
        state.toggle(a);
        assertEquals(before, state.maskedStateHash(onlyA, null));
    }

    @Test
    void allOnesSelectionEqualsGlobalHash() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        state.register();
        state.register();
        state.toggle(1);
        assertEquals(state.stateHash(), state.maskedStateHash(-1L, null));
    }

    @Test
    void spillWordSelectionIsRespected() {
        PackAttachments.PingPongState state = new PackAttachments.PingPongState();
        int last = -1;
        for (int i = 0; i < 70; i++) {
            last = state.register();
        }
        long[] wantedExtra = new long[] {1L << (last - 64)};
        long before = state.maskedStateHash(0L, wantedExtra);
        state.toggle(0);
        assertEquals(before, state.maskedStateHash(0L, wantedExtra));
        state.toggle(last);
        assertNotEquals(before, state.maskedStateHash(0L, wantedExtra));
        assertEquals(state.stateHash(), state.maskedStateHash(-1L, new long[] {-1L}));
    }
}
