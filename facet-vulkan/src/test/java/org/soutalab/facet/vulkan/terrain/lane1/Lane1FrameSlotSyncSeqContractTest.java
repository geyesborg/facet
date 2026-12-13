package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FrameSubmissionScheduler;

/**
 * Issue #1654: the per-slot sync-sequence arrays in {@link Lane1TerrainFrontend} were
 * hard-coded to length 3 ({@code new long[]{-1L, -1L, -1L}}) while every other per-slot
 * array follows {@link FrameSubmissionScheduler#FRAME_SLOTS}. With
 * {@code facet.vulkan.frameSlots=4} the terrain frontend crashed on slot 3 with an
 * ArrayIndexOutOfBoundsException in uploadFrameDescriptors before any frame warmed up.
 * This test executes the production allocation path and judges by the returned array's
 * state: its length must be the scheduler's slot count (whatever the configured value
 * is in this JVM) and every entry must start at -1 (full sync needed).
 */
class Lane1FrameSlotSyncSeqContractTest {

    @Test
    void syncSeqArraysFollowFrameSlotsAndStartUnsynced() {
        long[] seq = Lane1TerrainFrontend.newFrameSlotSyncSeq();
        assertEquals(FrameSubmissionScheduler.FRAME_SLOTS, seq.length,
                "per-slot sync sequence length must follow FRAME_SLOTS, not a literal 3");
        for (int slot = 0; slot < seq.length; slot++) {
            assertEquals(-1L, seq[slot], "slot " + slot + " must start unsynced (-1)");
        }
        // The exact access that crashed at frameSlots=4: the last slot must be addressable.
        seq[seq.length - 1] = 42L;
        assertEquals(42L, seq[seq.length - 1]);
    }
}
