package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ExtendedFixedState.AttachmentBlend;

/**
 * Perf seat 61 under #1822: {@code DirectGlStateTracker.colorMaskForBuffer}
 * is read for every attachment slot by {@code perAttachmentBlend} on each
 * direct-GL draw whose indexed state deviates, and it probed the per-buffer
 * colour-mask record twice on every hit ({@code containsKey} then
 * {@code get}) only to tell an absent record from a recorded mask of 0. Every
 * recorded mask is the 4 RGBA write bits -- both writers build it from the
 * channel booleans, directly in {@code colorMaski} or via the pinned
 * buffer-0 mask -- so a recorded value always lies in 0..15 and one
 * {@code getOrDefault(buf, -1)} probe answers the whole question: -1 is
 * absence, 0 stays a real all-channels-off record. Every outcome below is
 * the pre-change outcome.
 */
class DirectGlColorMaskSingleProbeContractTest {

    private static boolean bit(int mask, int channel) {
        return (mask & (1 << channel)) != 0;
    }

    private static void setLive(DirectGlStateTracker tracker, int mask) {
        tracker.colorMask(bit(mask, 0), bit(mask, 1), bit(mask, 2), bit(mask, 3));
    }

    private static void record(DirectGlStateTracker tracker, int buf, int mask) {
        tracker.colorMaski(buf, bit(mask, 0), bit(mask, 1), bit(mask, 2), bit(mask, 3));
    }

    @Test
    void everyRecordedMaskReadsBackAndAbsenceFollowsBufferZero() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        for (int live = 0; live < 16; live++) {
            // The unindexed form sets buffer 0's live mask and clears records.
            setLive(tracker, live);
            for (int mask = 0; mask < 16; mask++) {
                record(tracker, 3, mask);
                assertEquals(mask, tracker.colorMaskForBuffer(3),
                        "recorded mask " + mask + " over live " + live);
                assertEquals(live, tracker.colorMaskForBuffer(4),
                        "absent buffer follows live " + live);
                assertEquals(live, tracker.colorMaskForBuffer(0));
                assertEquals(live, tracker.colorMaskForBuffer(-1));
            }
        }
    }

    @Test
    void recordedZeroIsNotAbsenceAndReassignmentSticks() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        // Buffer 0 defaults to all channels on.
        assertEquals(0xF, tracker.colorMaskForBuffer(1));
        record(tracker, 1, 0);
        assertEquals(0, tracker.colorMaskForBuffer(1), "all channels off is a record");
        assertEquals(0xF, tracker.colorMaskForBuffer(2), "absent still follows buffer 0");
        record(tracker, 1, 0x9);
        assertEquals(0x9, tracker.colorMaskForBuffer(1));
        record(tracker, 1, 0);
        assertEquals(0, tracker.colorMaskForBuffer(1));
        // A negative index records nothing.
        record(tracker, -2, 0);
        assertEquals(0xF, tracker.colorMaskForBuffer(2));
    }

    @Test
    void bufferZeroPinningAndUnindexedClearAreUnchanged() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        record(tracker, 2, 0x5);
        // Moving buffer 0 alone pins the unrecorded slots at the held mask.
        record(tracker, 0, 0xA);
        assertEquals(0xA, tracker.colorMaskForBuffer(0));
        assertEquals(0xF, tracker.colorMaskForBuffer(1), "pinned at the held mask");
        assertEquals(0x5, tracker.colorMaskForBuffer(2), "recorded slot survives pinning");
        assertEquals(0xF, tracker.colorMaskForBuffer(7), "pinned at the held mask");
        // A second buffer-0 move does not overwrite the pins, zero included.
        record(tracker, 0, 0);
        assertEquals(0, tracker.colorMaskForBuffer(0));
        assertEquals(0xF, tracker.colorMaskForBuffer(1));
        assertEquals(0x5, tracker.colorMaskForBuffer(2));
        // The unindexed form clears every record; all buffers follow buffer 0.
        setLive(tracker, 0x5);
        assertEquals(0x5, tracker.colorMaskForBuffer(1));
        assertEquals(0x5, tracker.colorMaskForBuffer(2));
        assertEquals(0x5, tracker.colorMaskForBuffer(7));
    }

    @Test
    void perAttachmentFoldReadsTheSameMasks() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        record(tracker, 1, 0);
        record(tracker, 2, 0x5);
        List<AttachmentBlend> attachments = tracker.perAttachmentBlend();
        assertEquals(8, attachments.size());
        assertEquals(0xF, attachments.get(0).colorWriteMask());
        assertEquals(0, attachments.get(1).colorWriteMask(), "recorded zero folds as zero");
        assertEquals(0x5, attachments.get(2).colorWriteMask());
        assertEquals(0xF, attachments.get(3).colorWriteMask(), "absent folds as buffer 0");
    }

    @Test
    void randomSequencesMatchThePresenceSemantics() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        // Reference model of the pre-change answers: a record map consulted by
        // presence, buffer 0's live mask as the fallback, pinning on a
        // buffer-0 move, clearing on the unindexed form.
        java.util.Map<Integer, Integer> records = new java.util.HashMap<>();
        int[] live = {0xF};
        Random random = new Random(0x1822_61L);
        for (int step = 0; step < 20_000; step++) {
            int buf = random.nextInt(10) - 1;
            int mask = random.nextInt(16);
            switch (random.nextInt(3)) {
                case 0 -> {
                    record(tracker, buf, mask);
                    if (buf == 0) {
                        if (mask != live[0]) {
                            for (int b = 1; b < 8; b++) {
                                records.putIfAbsent(b, live[0]);
                            }
                        }
                        live[0] = mask;
                    } else if (buf > 0) {
                        records.put(buf, mask);
                    }
                }
                case 1 -> {
                    setLive(tracker, mask);
                    records.clear();
                    live[0] = mask;
                }
                default -> {
                    int expected = buf > 0 && records.containsKey(buf)
                            ? records.get(buf) : live[0];
                    assertEquals(expected, tracker.colorMaskForBuffer(buf),
                            "step " + step + " buffer " + buf);
                }
            }
        }
    }
}
