package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmFrameState.ClearState;
import org.soutalab.facet.vulkan.GlsmFrameState.PendingClear;

/**
 * {@code ClearState}'s pending table was a {@code LinkedHashMap<Long, PendingClear>}, so
 * every latch, peek, consume and drop on the clear path boxed the target identity - and
 * identities are identity-hash and synthesised values far outside the Long cache, never
 * the small numbers the cache would have covered. The table is now keyed by the primitive
 * in its linked variant, so insertion order and every answer are the boxed table's.
 */
class ClearStatePendingPrimitiveContractTest {

    /** A synthesised raw-framebuffer identity, in the registry's {@code 1L << 42} space. */
    private static final long SYNTHESISED = (1L << 42) | 0x1234L;
    /** An identity-hash shaped value, likewise outside the Long cache. */
    private static final long HASH_SHAPED = 0x5DEECE66DL;

    @Test
    void pendingTableIsKeyedByThePrimitive() throws Exception {
        Field pending = ClearState.class.getDeclaredField("pending");
        assertEquals(it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap.class,
                pending.getType());
    }

    @Test
    void latchFoldPeekConsumeAnswerPerIdentity() {
        ClearState state = new GlsmFrameState().clearState();
        state.latch(SYNTHESISED, 0x4000, 0.25F, 0.5F, 0.75F, 1.0F, 1.0D, 7);
        state.latch(HASH_SHAPED, 0x4000, 1.0F, 0.0F, 0.0F, 1.0F, 1.0D, 8);
        // A depth-only fold on the first identity keeps its issued colour.
        state.latch(SYNTHESISED, 0x0100, 0.9F, 0.9F, 0.9F, 0.9F, 0.25D, 7);

        assertTrue(state.hasPending(SYNTHESISED));
        assertTrue(state.hasPending(HASH_SHAPED));
        assertFalse(state.hasPending(0L));
        assertFalse(state.hasPending(Long.MIN_VALUE));
        assertEquals(3L, state.pendingIssues());

        PendingClear folded = state.peek(SYNTHESISED);
        assertNotNull(folded);
        assertEquals(0x4100, folded.mask);
        assertEquals(0.25F, folded.red);
        assertEquals(0.25D, folded.depth);
        assertEquals(2, folded.issues);
        assertNull(state.peek(0L));

        PendingClear consumed = state.consume(SYNTHESISED);
        assertNotNull(consumed);
        assertEquals(2, consumed.issues);
        assertFalse(state.hasPending(SYNTHESISED));
        assertTrue(state.hasPending(HASH_SHAPED));
        assertNull(state.consume(SYNTHESISED));
        assertEquals(2L, state.appliedTotal());
        assertTrue(state.identityHolds());
    }

    @Test
    void dropRestoreAndRescueKeepTheAccounting() {
        ClearState state = new GlsmFrameState().clearState();
        state.latch(0L, 0x4000, 0.0F, 0.0F, 0.0F, 1.0F, 1.0D, 0);
        state.latch(SYNTHESISED, 0x4100, 0.5F, 0.5F, 0.5F, 1.0F, 0.5D, 7);

        PendingClear snapshot = state.peek(SYNTHESISED);
        assertNotNull(snapshot);
        state.dropPending(SYNTHESISED);
        assertFalse(state.hasPending(SYNTHESISED));
        assertEquals(1L, state.droppedTotal());

        // The recording rollback puts the snapshot back exactly; a null snapshot removes.
        state.restore(SYNTHESISED, snapshot);
        assertTrue(state.hasPending(SYNTHESISED));
        PendingClear restored = state.peek(SYNTHESISED);
        assertNotNull(restored);
        assertEquals(0x4100, restored.mask);
        assertEquals(1, restored.issues);
        state.restore(SYNTHESISED, null);
        assertFalse(state.hasPending(SYNTHESISED));

        // A rescued carried clear folds into the identity's pending record.
        state.rescueCarriedToPending(0L, 0x0100, new float[] {0.0F, 0.0F, 0.0F, 1.0F}, 0.75D);
        PendingClear rescued = state.peek(0L);
        assertNotNull(rescued);
        assertEquals(0x4100, rescued.mask);
        assertEquals(0.75D, rescued.depth);
        assertEquals(2, rescued.issues);
        assertEquals(2L, state.pendingIssues());
    }
}
