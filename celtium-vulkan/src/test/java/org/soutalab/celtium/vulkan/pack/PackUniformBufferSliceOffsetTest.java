package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.shader.PackStageSlice;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The slice offset arithmetic of the pack uniform buffer (diagnosis T0-4b): three
 * slices per frame slot, laid out slice-major inside the slot, the slot ring
 * wrapping by floorMod exactly as the single-block layout did. The GPU buffer
 * itself needs a device; the arithmetic every bind depends on does not.
 */
class PackUniformBufferSliceOffsetTest {

    private static final int SLOTS = 3;
    private static final long SLICE_STRIDE = 512L;

    @Test
    void slicesTileTheSlotInStageOrder() {
        assertEquals(0L, PackUniformBuffer.stageOffsetOf(0, PackStageSlice.GBUFFER, SLOTS, SLICE_STRIDE));
        assertEquals(512L, PackUniformBuffer.stageOffsetOf(0, PackStageSlice.SHADOW, SLOTS, SLICE_STRIDE));
        assertEquals(1024L, PackUniformBuffer.stageOffsetOf(0, PackStageSlice.FULLSCREEN, SLOTS, SLICE_STRIDE));
        assertEquals(1536L, PackUniformBuffer.stageOffsetOf(1, PackStageSlice.GBUFFER, SLOTS, SLICE_STRIDE));
        assertEquals(2048L, PackUniformBuffer.stageOffsetOf(1, PackStageSlice.SHADOW, SLOTS, SLICE_STRIDE));
        assertEquals(4096L, PackUniformBuffer.stageOffsetOf(2, PackStageSlice.FULLSCREEN, SLOTS, SLICE_STRIDE));
    }

    @Test
    void theSlotRingWraps() {
        for (PackStageSlice slice : PackStageSlice.values()) {
            assertEquals(PackUniformBuffer.stageOffsetOf(0, slice, SLOTS, SLICE_STRIDE),
                    PackUniformBuffer.stageOffsetOf(SLOTS, slice, SLOTS, SLICE_STRIDE));
            assertEquals(PackUniformBuffer.stageOffsetOf(SLOTS - 1, slice, SLOTS, SLICE_STRIDE),
                    PackUniformBuffer.stageOffsetOf(-1, slice, SLOTS, SLICE_STRIDE));
        }
    }

    @Test
    void noTwoSlicesShareAnOffset() {
        Set<Long> seen = new HashSet<>();
        for (int slot = 0; slot < SLOTS; slot++) {
            for (PackStageSlice slice : PackStageSlice.values()) {
                assertTrue(seen.add(PackUniformBuffer.stageOffsetOf(slot, slice, SLOTS, SLICE_STRIDE)),
                        "slot " + slot + " slice " + slice + " collides with another slice");
            }
        }
        assertEquals(SLOTS * PackStageSlice.values().length, seen.size());
    }
}
