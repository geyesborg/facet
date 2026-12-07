package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Per-name buffer state (0.3 harvest S5-T13, the buffer-state half).
 * <p>
 * {@link GlsmBufferState} keeps each GL buffer name's storage, readable range and generations
 * side by side. The contract a recycled name needs: removing a name's storage forgets
 * <em>everything</em> recorded under that name - storage, readable range and both generation
 * counters - so a name reissued to a new buffer starts clean instead of inheriting the previous
 * buffer's readable range (an inherited range would let a later read claim bytes the new buffer
 * never made readable). Other names' state is untouched. Buffer names here are far outside any
 * range the live paths allocate, and the state is removed again at the end of each test.
 */
class GlsmBufferStateNameContractTest {

    private static final int NAME = 0x5EED_0001;
    private static final int OTHER = 0x5EED_0002;

    @Test
    void removingANameForgetsItsWholeRecord() {
        GlsmBufferState state = GlsmBufferState.current();
        ByteBuffer storage = ByteBuffer.allocate(16);
        try {
            state.putStorage(NAME, storage);
            state.readableRange(NAME, 0x1000L, 64L);
            assertSame(storage, state.storage(NAME), "premise: the storage is recorded");
            assertArrayEquals(new long[] {0x1000L, 64L}, state.readableRange(NAME),
                    "premise: the readable range is recorded");

            state.removeStorage(NAME);

            assertNull(state.storage(NAME));
            assertNull(state.readableRange(NAME),
                    "the readable range is forgotten with the storage, not inherited by the next "
                            + "buffer issued this name");
            assertEquals(0, state.respecGeneration(NAME),
                    "the generation counters restart with the name");
        } finally {
            state.removeStorage(NAME);
        }
    }

    @Test
    void removingOneNameLeavesTheOthersAlone() {
        GlsmBufferState state = GlsmBufferState.current();
        ByteBuffer other = ByteBuffer.allocate(16);
        try {
            state.putStorage(OTHER, other);
            state.readableRange(OTHER, 0x2000L, 32L);
            state.putStorage(NAME, ByteBuffer.allocate(16));

            state.removeStorage(NAME);

            assertSame(other, state.storage(OTHER));
            assertArrayEquals(new long[] {0x2000L, 32L}, state.readableRange(OTHER));
        } finally {
            state.removeStorage(NAME);
            state.removeStorage(OTHER);
        }
    }
}
