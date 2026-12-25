package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link FramebufferAttachmentTable#attachColor} refuses a slot outside the
 * record's {@code COLOR_SLOTS} seats whole: it stores nothing, creates no
 * blank slot record, and does not bump the version. Before the guard the
 * out-of-range seat still allocated an all-zero slot record (suppressing
 * {@code colorAttachments}' slot-0 fallback, so a caller's scratch tuple was
 * zeroed for a framebuffer with no attachments at all) and bumped the
 * version, invalidating the colour lookup cache for a change that never
 * happened.
 */
class FramebufferAttachColorOutOfRangeSlotContractTest {

    // GL names no other test in this suite records attachments for.
    private static final int FBO_FRESH = 0x5EED_1329;
    private static final int FBO_LIVE = 0x5EED_1330;

    @Test
    void anOutOfRangeSlotOnAFreshFramebufferStoresNothingAtAll() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_FRESH);
        long version = table.version();
        try {
            table.attachColor(FBO_FRESH, FramebufferAttachmentTable.COLOR_SLOTS, 401);
            table.attachColor(FBO_FRESH, -1, 402);

            assertEquals(version, table.version(),
                    "a refused seat is not a change, so the version must not move");
            assertEquals(0, table.colorTexture(FBO_FRESH));
            assertEquals(0, table.framebufferOfTexture(401));
            assertEquals(0, table.framebufferOfTexture(402));

            // No blank slot record: colorAttachments takes its no-record path
            // and writes only slot 0, leaving the rest of the caller's tuple.
            int[] out = new int[FramebufferAttachmentTable.COLOR_SLOTS];
            Arrays.fill(out, -7);
            table.colorAttachments(FBO_FRESH, out);
            assertEquals(0, out[0]);
            for (int slot = 1; slot < out.length; slot++) {
                assertEquals(-7, out[slot],
                        "slot " + slot + " must stay untouched without a slot record");
            }

            // The refusal does not poison the framebuffer: a valid seat records.
            table.attachColor(FBO_FRESH, 0, 403);
            assertEquals(403, table.colorTexture(FBO_FRESH));
            assertEquals(FBO_FRESH, table.framebufferOfTexture(403));
        } finally {
            table.framebufferDeleted(FBO_FRESH);
        }
    }

    @Test
    void anOutOfRangeSlotLeavesALiveRecordAndItsVersionUntouched() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_LIVE);
        try {
            table.attachColor(FBO_LIVE, 0, 411);
            table.attachColor(FBO_LIVE, 1, 412);
            long version = table.version();

            table.attachColor(FBO_LIVE, FramebufferAttachmentTable.COLOR_SLOTS, 413);
            table.attachColor(FBO_LIVE, Integer.MIN_VALUE, 0);

            assertEquals(version, table.version());
            int[] out = new int[FramebufferAttachmentTable.COLOR_SLOTS];
            table.colorAttachments(FBO_LIVE, out);
            assertArrayEquals(new int[] {411, 412, 0, 0, 0, 0, 0, 0}, out);
            assertEquals(FBO_LIVE, table.framebufferOfTexture(411));
            assertEquals(0, table.framebufferOfTexture(413));

            // In-range behaviour is unchanged, including detaching slot 0.
            table.attachColor(FBO_LIVE, 0, 0);
            assertEquals(0, table.colorTexture(FBO_LIVE));
            assertEquals(412, table.colorSlot(FBO_LIVE, 1));
        } finally {
            table.framebufferDeleted(FBO_LIVE);
        }
    }
}
