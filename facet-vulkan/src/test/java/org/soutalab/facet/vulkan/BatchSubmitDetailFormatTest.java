package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies {@link VulkanContext#formatBatchSubmitDetail} renders the composition the
 * issue #1878 separation turns on: the batch identity, the cross-queue timeline wait it
 * carries, and each entry's kind, command buffer and semaphore counts. The formatter is
 * a device-free pure extraction, so this test executes the production code path.
 */
class BatchSubmitDetailFormatTest {

    @Test
    void rendersWaitAndPerEntryComposition() {
        String detail = VulkanContext.formatBatchSubmitDetail(
                2073L, 2073L,
                140012345678L, 41L, 0x1000,
                false,
                new int[]{2, -1, -1, -1, -1},
                new boolean[]{false, true, false, true, false},
                new long[]{0x1000L, 0x2000L, 0L, 0x4000L, 0x5000L},
                new int[]{1, 0, 0, 0, 0},
                new int[]{0, 0, 0, 0, 1});
        assertEquals("serial=2073 timelineValue=2073"
                + " waitTimeline{sem=140012345678 value=41 stage=0x1000}"
                + " resolverBatch=false entries=5 ["
                + "0:frame2/cb=0x1000/w1/s0"
                + " 1:external/cb=0x2000/w0/s0"
                + " 2:deferred/cb=null/w0/s0"
                + " 3:external/cb=0x4000/w0/s0"
                + " 4:deferred/cb=0x5000/w0/s1]", detail);
    }

    /**
     * The content-flag form (#1878 bisect) appends a {@code /k=} suffix per
     * entry naming what a plain deferred entry carries (T texture staging,
     * U upload ring, R resolver-born, G frame-generation stamp), so the
     * entries of a hanging batch can be separated by content. A null flags
     * array must render exactly the counted form.
     */
    @Test
    void rendersContentFlagSuffix() {
        String detail = VulkanContext.formatBatchSubmitDetail(
                2015L, 2015L,
                0L, 0L, 0x0,
                false,
                new int[]{-1, -1, 0},
                new boolean[]{false, false, false},
                new long[]{0x1000L, 0x2000L, 0x3000L},
                new int[]{0, 0, 1},
                new int[]{0, 0, 1},
                new int[]{VulkanContext.SUBMIT_CONTENT_TEXTURE_STAGING
                        | VulkanContext.SUBMIT_CONTENT_UPLOAD_RING,
                        0,
                        VulkanContext.SUBMIT_CONTENT_RESOLVER
                        | VulkanContext.SUBMIT_CONTENT_FRAME_GENERATION},
                3);
        assertEquals("serial=2015 timelineValue=2015"
                + " waitTimeline{sem=0 value=0 stage=0x0}"
                + " resolverBatch=false entries=3 ["
                + "0:deferred/cb=0x1000/w0/s0/k=TU"
                + " 1:deferred/cb=0x2000/w0/s0/k=-"
                + " 2:frame0/cb=0x3000/w1/s1/k=RG]", detail);
        String unflagged = VulkanContext.formatBatchSubmitDetail(
                2015L, 2015L, 0L, 0L, 0x0, false,
                new int[]{-1, -1, 0}, new boolean[]{false, false, false},
                new long[]{0x1000L, 0x2000L, 0x3000L},
                new int[]{0, 0, 1}, new int[]{0, 0, 1}, null, 3);
        assertEquals("serial=2015 timelineValue=2015"
                + " waitTimeline{sem=0 value=0 stage=0x0}"
                + " resolverBatch=false entries=3 ["
                + "0:deferred/cb=0x1000/w0/s0"
                + " 1:deferred/cb=0x2000/w0/s0"
                + " 2:frame0/cb=0x3000/w1/s1]", unflagged);
    }

    /**
     * The entry-count form (#1822) must render exactly what the exact-length form
     * renders for the same first {@code count} slots, ignoring any stale tail the
     * caller's grow-only scratch still holds beyond {@code count}.
     */
    @Test
    void countedFormIgnoresStaleTailAndMatchesTrimmedForm() {
        Random random = new Random(0x1822L);
        for (int trial = 0; trial < 200; trial++) {
            int capacity = random.nextInt(24);
            int count = capacity == 0 ? 0 : random.nextInt(capacity + 1);
            int[] frameSlots = new int[capacity];
            boolean[] externalFlags = new boolean[capacity];
            long[] addresses = new long[capacity];
            int[] waitCounts = new int[capacity];
            int[] signalCounts = new int[capacity];
            for (int i = 0; i < capacity; i++) {
                frameSlots[i] = random.nextInt(6) - 1;
                externalFlags[i] = random.nextBoolean();
                addresses[i] = random.nextBoolean() ? 0L : random.nextLong() >>> 1;
                waitCounts[i] = random.nextInt(4);
                signalCounts[i] = random.nextInt(4);
            }
            long serial = random.nextLong() >>> 1;
            String counted = VulkanContext.formatBatchSubmitDetail(
                    serial, 3L, 99L, 2L, 0x400, trial % 2 == 0,
                    frameSlots, externalFlags, addresses, waitCounts, signalCounts, count);
            String trimmed = VulkanContext.formatBatchSubmitDetail(
                    serial, 3L, 99L, 2L, 0x400, trial % 2 == 0,
                    Arrays.copyOf(frameSlots, count), Arrays.copyOf(externalFlags, count),
                    Arrays.copyOf(addresses, count), Arrays.copyOf(waitCounts, count),
                    Arrays.copyOf(signalCounts, count));
            assertEquals(trimmed, counted, "trial " + trial + " count " + count);
        }
    }

    @Test
    void countedFormRejectsCountOutsideArrays() {
        assertThrows(IllegalArgumentException.class, () ->
                VulkanContext.formatBatchSubmitDetail(
                        1L, 0L, 0L, 0L, 0, false,
                        new int[2], new boolean[2], new long[2], new int[2], new int[2], 3));
        assertThrows(IllegalArgumentException.class, () ->
                VulkanContext.formatBatchSubmitDetail(
                        1L, 0L, 0L, 0L, 0, false,
                        new int[2], new boolean[1], new long[2], new int[2], new int[2], 2));
    }

    @Test
    void rendersNoWaitBatchWithZeroEntries() {
        String detail = VulkanContext.formatBatchSubmitDetail(
                7L, 0L, 0L, 0L, 0, true,
                new int[0], new boolean[0], new long[0], new int[0], new int[0]);
        assertEquals("serial=7 timelineValue=0"
                + " waitTimeline{sem=0 value=0 stage=0x0}"
                + " resolverBatch=true entries=0 []", detail);
    }
}
