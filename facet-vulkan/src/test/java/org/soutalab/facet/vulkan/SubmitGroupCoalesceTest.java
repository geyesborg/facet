package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies {@link VulkanContext#planSubmitGroupsInto(boolean[], boolean[], int, int[])} coalesces
 * {@code [wait-only, plain..., signal-only]} into a single {@code VkSubmitInfo} while preserving
 * strict submit boundaries whenever a wait follows a signal or a second wait/signal arrives.
 */
class SubmitGroupCoalesceTest {

    private static int[] plan(boolean[] hasWaits, boolean[] hasSignals) {
        int[] sizes = new int[hasWaits.length];
        int count = VulkanContext.planSubmitGroupsInto(hasWaits, hasSignals, hasWaits.length, sizes);
        int[] out = new int[count];
        System.arraycopy(sizes, 0, out, 0, count);
        return out;
    }

    @Test
    void waitOnlyFollowedBySignalOnlyCoalescesIntoOneSubmitInfo() {
        // Classic direct-present frame: [frameCmd (waits acquire), transitionCmd (signals renderFinished)]
        int[] groups = plan(
                new boolean[]{true, false},
                new boolean[]{false, true});
        assertArrayEquals(new int[]{2}, groups);
    }

    @Test
    void waitOnlyPlainAndSignalOnlyCoalesceIntoOneSubmitInfo() {
        // [wait, plain, plain, signal] -> single VkSubmitInfo
        int[] groups = plan(
                new boolean[]{true, false, false, false},
                new boolean[]{false, false, false, true});
        assertArrayEquals(new int[]{4}, groups);
    }

    @Test
    void signalFollowedByPlainSplitsBeforePlain() {
        // A signal must end the group so the next plain entry does not delay the signal.
        int[] groups = plan(
                new boolean[]{false, false},
                new boolean[]{true, false});
        assertArrayEquals(new int[]{1, 1}, groups);
    }

    @Test
    void waitFollowedBySecondWaitSplitsBeforeSecondWait() {
        // A second wait starts a new VkSubmitInfo so the first entry does not wait on the second's semaphore.
        int[] groups = plan(
                new boolean[]{true, true},
                new boolean[]{false, false});
        assertArrayEquals(new int[]{1, 1}, groups);
    }

    @Test
    void singleEntryWithBothWaitAndSignalIsOneGroup() {
        // Folded direct-present frame: single command buffer waiting on acquire and signalling renderFinished.
        int[] groups = plan(
                new boolean[]{true},
                new boolean[]{true});
        assertArrayEquals(new int[]{1}, groups);
    }

    @Test
    void plainEntriesFollowedByWaitSplitBeforeWait() {
        // [plain, wait] must split so plain does not unnecessarily wait on the second entry's semaphore.
        int[] groups = plan(
                new boolean[]{false, true},
                new boolean[]{false, false});
        assertArrayEquals(new int[]{1, 1}, groups);
    }

    @Test
    void emptyInputProducesZeroGroups() {
        int[] sizes = new int[4];
        assertEquals(0, VulkanContext.planSubmitGroupsInto(new boolean[0], new boolean[0], 0, sizes));
    }
}
