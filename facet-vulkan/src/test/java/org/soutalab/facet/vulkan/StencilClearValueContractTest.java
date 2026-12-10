package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmFrameState.ClearState;
import org.soutalab.facet.vulkan.GlsmFrameState.PendingClear;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * q-facet-v040-0646 (C-11 stencil): a non-zero {@code glClearStencil} value must reach
 * every clear application seat. Before this fix the value lived only in the Lane 3 state
 * tracker; the frame latch, the queued clear and the pair clear all recorded
 * {@code stencil(0)}, and a stencil-only queued clear was dropped in-pass entirely
 * (FP2's {@code glClearStencil(127)} + {@code glClear(GL_STENCIL_BUFFER_BIT)} shape).
 * These tests pin the value's trip through the shared seams; they prove nothing about a
 * recorded frame.
 */
class StencilClearValueContractTest {

    @Test
    void thePendingSnapshotCarriesTheIssuedStencilValue() {
        FramebufferClearState state = FramebufferClearState.current();
        state.clearStencil(127);
        state.issue(0x0400, 0, true);
        assertEquals(127, state.pendingStencil());
        assertEquals(127, state.lastMainStencil());
        // A later colour-only clear must not replace the stencil snapshot (per-buffer rule).
        state.clearStencil(3);
        state.issue(0x4000, 0, true);
        assertEquals(127, state.pendingStencil(),
                "colour-only issue leaves the stencil snapshot alone");
        state.consumePending();
        state.clearStencil(0);
    }

    @Test
    void thePendingRecordFoldCarriesStencilPerBuffer() {
        ClearState clearState = new ClearState();
        clearState.latch(7L, 0x0400, 0f, 0f, 0f, 1f, 1.0, 0, 0xF, 127);
        clearState.latch(7L, 0x4100, 1f, 1f, 1f, 1f, 0.5, 0, 0xF, 3);
        PendingClear pending = clearState.peek(7L);
        assertEquals(127, pending.stencil,
                "a colour+depth fold does not overwrite the stencil-naming clear's value");
        clearState.latch(7L, 0x0400, 0f, 0f, 0f, 1f, 1.0, 0, 0xF, 42);
        assertEquals(42, clearState.peek(7L).stencil,
                "the latest stencil-naming clear wins");
    }

    @Test
    void theQueuedClearAndRescueCarryTheStencilValue() {
        FramebufferClearState state = FramebufferClearState.current();
        state.clearStencil(127);
        QueuedClear clear = new QueuedClear(0x0400, new float[4], 1.0, 0xF);
        assertEquals(127, clear.stencil, "queued clear snapshots the live issued value");
        ClearState clearState = new ClearState();
        clearState.rescueCarriedToPending(9L, clear.mask, clear.rgba, clear.depth,
                clear.channelMask, clear.stencil);
        assertEquals(127, clearState.peek(9L).stencil,
                "the discard rescue folds the same value back into the pending record");
        state.clearStencil(0);
    }

    @Test
    void aPartialStencilWriteMaskStripsTheLane2StencilBit() {
        // q-1167: Lane 2's native clears erase every stencil bit, so effectiveClearMask
        // strips the stencil bit unless the front write mask names the whole plane;
        // the Lane 3 divert in the capture entrance carries the masked clear itself.
        NativeRasterState raster = NativeRasterState.current();
        int saved = raster.stencilWriteMask();
        try {
            raster.stencilWriteMask(0xFFFFFFFF);
            assertEquals(0x4400, FramebufferClearState.effectiveClearMask(0x4400),
                    "GL default full mask keeps the stencil bit");
            raster.stencilWriteMask(0xFF);
            assertEquals(0x4400, FramebufferClearState.effectiveClearMask(0x4400),
                    "8-bit full mask keeps the stencil bit");
            raster.stencilWriteMask(0x0F);
            assertEquals(0x4000, FramebufferClearState.effectiveClearMask(0x4400),
                    "partial mask strips the stencil bit, colour half untouched");
            raster.stencilWriteMask(0);
            assertEquals(0x4000, FramebufferClearState.effectiveClearMask(0x4400),
                    "zero mask strips the stencil bit");
            raster.stencilWriteMask(0x100);
            assertEquals(0x4000, FramebufferClearState.effectiveClearMask(0x4400),
                    "bits above the plane name nothing and strip the stencil bit");
        } finally {
            raster.stencilWriteMask(saved);
        }
    }
}
