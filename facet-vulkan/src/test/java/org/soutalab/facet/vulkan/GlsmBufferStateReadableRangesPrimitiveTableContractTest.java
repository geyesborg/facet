package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Perf seat 86 under #1822: {@link GlsmBufferState}'s readable-range table is keyed by the
 * primitive buffer name instead of boxing it, like every sibling table in that owner. A range
 * is never stored null, so recorded/absent, replacement and the forget-on-remove contract must
 * answer exactly as the boxed table did - including at a name far past the Integer cache and
 * at name 0. Names here are far outside any range the live paths allocate, and every record is
 * removed again at the end of each test.
 */
class GlsmBufferStateReadableRangesPrimitiveTableContractTest {

    private static final int NAME = 0x5EED_1001;
    private static final int OTHER = 0x5EED_1002;

    @Test
    void readableRangeTableIsPrimitiveKeyed() throws Exception {
        assertEquals(Int2ObjectOpenHashMap.class,
                GlsmBufferState.class.getDeclaredField("readableRanges").getType());
    }

    @Test
    void recordedRangeReadsBackAndReplacementWins() {
        GlsmBufferState state = GlsmBufferState.current();
        try {
            assertNull(state.readableRange(NAME), "absent answers null");
            state.readableRange(NAME, 0x1000L, 64L);
            assertArrayEquals(new long[] {0x1000L, 64L}, state.readableRange(NAME));
            state.readableRange(NAME, 0x2000L, 32L);
            assertArrayEquals(new long[] {0x2000L, 32L}, state.readableRange(NAME),
                    "re-recording replaces, it does not merge");
            assertNull(state.readableRange(OTHER), "other names stay absent");
        } finally {
            state.removeStorage(NAME);
            state.removeStorage(OTHER);
        }
    }

    @Test
    void nameZeroIsAnOrdinaryKey() {
        GlsmBufferState state = GlsmBufferState.current();
        try {
            state.readableRange(0, 0x3000L, 16L);
            assertArrayEquals(new long[] {0x3000L, 16L}, state.readableRange(0));
        } finally {
            state.removeStorage(0);
        }
        assertNull(state.readableRange(0), "removing name 0 forgets its range too");
    }

    @Test
    void removingStorageForgetsOnlyThatNamesRange() {
        GlsmBufferState state = GlsmBufferState.current();
        try {
            state.putStorage(NAME, ByteBuffer.allocate(16));
            state.readableRange(NAME, 0x1000L, 64L);
            state.putStorage(OTHER, ByteBuffer.allocate(16));
            state.readableRange(OTHER, 0x2000L, 32L);

            state.removeStorage(NAME);

            assertNull(state.readableRange(NAME),
                    "the range is forgotten with the storage, not inherited by a recycled name");
            assertArrayEquals(new long[] {0x2000L, 32L}, state.readableRange(OTHER),
                    "the other name's range is untouched");
            state.removeStorage(NAME);
            assertNull(state.readableRange(NAME), "removing an absent name stays a no-op");
        } finally {
            state.removeStorage(NAME);
            state.removeStorage(OTHER);
        }
    }
}
