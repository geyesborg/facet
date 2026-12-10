package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmFrameState.ClearState;
import org.soutalab.facet.vulkan.GlsmFrameState.PendingClear;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_A_BIT;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_B_BIT;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_G_BIT;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_R_BIT;

/**
 * The BH-10 masked-clear contract: a {@code glClear} issued under a partial
 * {@code glColorMask} must erase only the channels the mask names.
 * <p>
 * What these tests prove: the routing decision and the mask arithmetic at the seams the
 * seats share ({@link MaskedClearDraw}'s pure decisions), and that the channel mask each
 * clear was issued under survives the trip through the clear state (the stub's snapshot,
 * the pending record's fold, the carried reservation and its rescue, the queued clear a
 * group carries) unchanged and unmixed with any other clear's mask. They prove nothing
 * about a frame - a green test here is not evidence that a masked draw was recorded, only
 * that every seat reads the same decision and the same mask value.
 */
class MaskedClearContractTest {

    // ------------------------------------------------------------ (a) full mask stays native

    @Test
    void theFullMaskNeverTakesTheMaskedForm() {
        assertFalse(MaskedClearDraw.requiresMaskedForm(0xF),
                "a full-mask clear stays on the native path, byte-identical");
        assertFalse(MaskedClearDraw.requiresMaskedForm(0),
                "an all-off mask names no channel; the effective buffer mask drops the "
                        + "colour bit before any seat sees the clear");
    }

    @Test
    void theEffectiveBufferMaskKeepsTheColourBitUnderAFullChannelMask() {
        // The choke point the latch, the pending mask and every replay read: under the
        // default full colour mask a colour+depth clear keeps both bits.
        assertEquals(0x4100, FramebufferClearState.effectiveClearMask(0x4100));
    }

    // ------------------------------------------------------------ (b) partial mask writes only its channels

    @Test
    void everyPartialMaskTakesTheMaskedForm() {
        assertTrue(MaskedClearDraw.requiresMaskedForm(0x1), "red only (the anaglyph pass)");
        assertTrue(MaskedClearDraw.requiresMaskedForm(0x6), "green+blue (the other anaglyph pass)");
        assertTrue(MaskedClearDraw.requiresMaskedForm(0x7), "no alpha");
        assertTrue(MaskedClearDraw.requiresMaskedForm(0x8), "alpha only");
        assertTrue(MaskedClearDraw.requiresMaskedForm(0xE), "no red");
    }

    @Test
    void onlyAPartialStencilMaskTakesTheMaskedForm() {
        // q-facet-v040-1153: the stencil twin of the colour routing above.
        assertFalse(MaskedClearDraw.requiresMaskedStencilForm(0xFF),
                "a full stencil mask stays on the native path");
        assertFalse(MaskedClearDraw.requiresMaskedStencilForm(0xFFFFFFFF),
                "bits above the stencil width do not make the mask partial");
        assertFalse(MaskedClearDraw.requiresMaskedStencilForm(0),
                "an all-off mask drops the stencil aspect before any seat");
        assertFalse(MaskedClearDraw.requiresMaskedStencilForm(0x100),
                "a mask naming no stencil bit drops the aspect too");
        assertTrue(MaskedClearDraw.requiresMaskedStencilForm(0x0F), "low nibble only");
        assertTrue(MaskedClearDraw.requiresMaskedStencilForm(0xF0), "high nibble only");
        assertTrue(MaskedClearDraw.requiresMaskedStencilForm(0x55), "alternating bits");
    }

    @Test
    void theChannelMappingIsBitForBit() {
        assertEquals(VK_COLOR_COMPONENT_R_BIT, MaskedClearDraw.vkComponentMask(0x1));
        assertEquals(VK_COLOR_COMPONENT_G_BIT, MaskedClearDraw.vkComponentMask(0x2));
        assertEquals(VK_COLOR_COMPONENT_B_BIT, MaskedClearDraw.vkComponentMask(0x4));
        assertEquals(VK_COLOR_COMPONENT_A_BIT, MaskedClearDraw.vkComponentMask(0x8));
        assertEquals(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_B_BIT,
                MaskedClearDraw.vkComponentMask(0x5));
        assertEquals(0xF, MaskedClearDraw.vkComponentMask(0xF));
        assertEquals(0, MaskedClearDraw.vkComponentMask(0));
    }

    @Test
    void theWriteMasksNameOnlyTheMaskedChannels() {
        int redOnly = VK_COLOR_COMPONENT_R_BIT;
        // The queued-clear seat mirrors the native footprint: attachment 0 receives the
        // clear, the rest receive nothing.
        assertArrayEquals(new int[] {redOnly, 0, 0},
                MaskedClearDraw.writeMasks(3, 0x1, 0));
        // The deferred and image-level seats clear every slot with the one colour: every
        // slot carries the channel mask.
        int rgb = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT;
        assertArrayEquals(new int[] {rgb, rgb}, MaskedClearDraw.writeMasks(2, 0x7, -1));
        assertArrayEquals(new int[] {VK_COLOR_COMPONENT_A_BIT},
                MaskedClearDraw.writeMasks(1, 0x8, -1));
    }

    @Test
    void thePendingRecordCarriesTheChannelMaskUnderTheColourRule() {
        ClearState state = new GlsmFrameState().clearState();
        state.latch(9L, 0x4000, 0.1F, 0.2F, 0.3F, 0.4F, 1.0D, 3, 0x1);
        PendingClear peeked = state.peek(9L);
        assertNotNull(peeked);
        assertEquals(0x1, peeked.channelMask);

        // A later depth-only clear must not replace it - the per-buffer rule the colour
        // values already follow.
        state.latch(9L, 0x0100, 0.9F, 0.9F, 0.9F, 0.9F, 0.25D, 3, 0x6);
        assertEquals(0x1, state.peek(9L).channelMask);

        // A later colour clear replaces it, with its own mask - the latest colour clear is
        // the one whose values the record carries.
        state.latch(9L, 0x4000, 0.5F, 0.5F, 0.5F, 1.0F, 1.0D, 3, 0x6);
        assertEquals(0x6, state.peek(9L).channelMask);
        assertTrue(state.identityHolds());
    }

    @Test
    void theStubSnapshotsTheMaskAtIssueTime() {
        FramebufferClearState stub = FramebufferClearState.current();
        NativeRasterState raster = NativeRasterState.current();
        int savedMask = raster.colorMask();
        stub.consumePending();
        try {
            raster.colorMask(0x1);
            stub.issue(0x4000, 0, true);
            assertEquals(0x1, stub.pendingChannelMask());
            assertEquals(0x1, stub.lastMainChannelMask());

            // A depth-only issue does not move the snapshot.
            raster.colorMask(0x6);
            stub.issue(0x0100, 0, true);
            assertEquals(0x1, stub.pendingChannelMask());

            // Restoring the live mask to full does not rewrite the issued clear's mask:
            // the snapshot, not the live state, is what application reads.
            raster.colorMask(0xF);
            assertEquals(0x1, stub.pendingChannelMask());

            // The next colour clear snapshots the mask IT was issued under.
            stub.issue(0x4000, 0, true);
            assertEquals(0xF, stub.pendingChannelMask());
            assertEquals(0xF, stub.lastMainChannelMask());
        } finally {
            raster.colorMask(savedMask);
            stub.consumePending();
        }
    }

    @Test
    void theLiveReadsAnswerTheNextClearWhileTheSnapshotStillAnswersThePrevious() {
        // The carried seat (facet$carryMainClearInQueue) runs inside the guest's glClear,
        // BEFORE the clear is recorded - and issue() is what refreshes the snapshot. So at
        // that seat the snapshot still answers the previous main clear, while the live
        // reads answer the clear being carried. #740 fixed the depth half of this; C-11
        // extends the same live read to the colour and the channel mask.
        FramebufferClearState stub = FramebufferClearState.current();
        NativeRasterState raster = NativeRasterState.current();
        int savedMask = raster.colorMask();
        float[] savedColour = new float[4];
        stub.clearColor(savedColour);
        stub.consumePending();
        try {
            raster.colorMask(0x1);
            stub.clearColor(0.1F, 0.2F, 0.3F, 0.4F);
            stub.issue(0x4000, 0, true);

            // The guest re-aims colour and mask for the next clear; that clear has not
            // been recorded yet, so issue() has not run for it.
            raster.colorMask(0x8);
            stub.clearColor(0.9F, 0.8F, 0.7F, 0.6F);

            float[] snapshot = new float[4];
            stub.mainClearValues(snapshot);
            assertArrayEquals(new float[] {0.1F, 0.2F, 0.3F, 0.4F}, snapshot, 0.0F,
                    "the snapshot still answers the previous main clear");
            assertEquals(0x1, stub.lastMainChannelMask());

            float[] live = new float[4];
            stub.clearColor(live);
            assertArrayEquals(new float[] {0.9F, 0.8F, 0.7F, 0.6F}, live, 0.0F,
                    "the live colour is the clear now being issued");
            assertEquals(0x8, raster.colorMask(),
                    "the live channel mask is the mask this clear was issued under");
        } finally {
            raster.colorMask(savedMask);
            stub.clearColor(savedColour[0], savedColour[1], savedColour[2], savedColour[3]);
            stub.consumePending();
        }
    }

    @Test
    void theQueuedClearCarriesItsOwnMask() {
        QueuedClear clear = new QueuedClear(0x4100, new float[] {1F, 0F, 0F, 1F}, 1.0D, 0x1);
        assertEquals(0x1, clear.channelMask);
        // The legacy constructor is the full mask: a clear nobody threaded a mask for is a
        // native clear, never an accidental masked one.
        QueuedClear unthreaded = new QueuedClear(0x4100, new float[] {0F, 0F, 0F, 0F}, 1.0D);
        assertEquals(0xF, unthreaded.channelMask);
        assertFalse(MaskedClearDraw.requiresMaskedForm(unthreaded.channelMask));
    }

    // ------------------------------------------------------------ (c) no leak into later state

    @Test
    void theRescueKeepsTheCarriedClearsMaskAfterTheReservationIsSpent() {
        ClearState state = new GlsmFrameState().clearState();
        float[] rgba = new float[] {0.25F, 0.5F, 0.75F, 1.0F};
        state.reserveCarried(0x4100, rgba, 1.0D, 5, 77L, 0x1);
        assertEquals(0x1, state.carriedChannelMask());
        state.noteQueuedCarried();

        // The reservation is spent at record time (facet$takeCarriedMainClear drops it,
        // resetting the mask to full) while the group still carries the clear: the rescue
        // must fold the QUEUED clear's mask, not the reservation's.
        state.clearCarried();
        assertEquals(0xF, state.carriedChannelMask());
        state.rescueCarriedToPending(42L, 0x4100, rgba, 1.0D, 0x1);
        PendingClear rescued = state.peek(42L);
        assertNotNull(rescued);
        assertEquals(0x1, rescued.channelMask);
        assertTrue(state.identityHolds());
    }

    @Test
    void aDroppedPartialMaskDoesNotLeakIntoTheNextClear() {
        ClearState state = new GlsmFrameState().clearState();
        float[] rgba = new float[] {0F, 0F, 0F, 0F};
        state.reserveCarried(0x4000, rgba, 1.0D, 5, 78L, 0x1);
        state.clearCarried();
        // The next clear latches with its own (full) mask; nothing of the dropped partial
        // reservation survives into it.
        state.latch(42L, 0x4000, 0F, 0F, 0F, 1.0F, 1.0D, 5, 0xF);
        PendingClear peeked = state.peek(42L);
        assertNotNull(peeked);
        assertEquals(0xF, peeked.channelMask);
        assertFalse(MaskedClearDraw.requiresMaskedForm(peeked.channelMask));
    }
}
