package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_COMPUTE_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_GRAPHICS_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_TRANSFER_BIT;

/**
 * BH-19 contract: present support is folded into device/queue candidate selection, so a configuration
 * whose first enumerated family cannot present falls through to a later family or device instead of
 * being chosen and refused at swapchain construction. The four cases the ruling names are pinned against
 * {@link QueueFamilySelection}, the pure policy both selection paths ({@code VulkanContext},
 * {@code VulkanBootstrap}) delegate to; the device-level cases run the same per-device scan the context
 * performs, over synthetic candidate lists.
 */
class PresentAwareSelectionContractTest {
    private static final int GT = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_TRANSFER_BIT;
    private static final int YES = QueueFamilySelection.PRESENT_SUPPORTED;
    private static final int NO = QueueFamilySelection.PRESENT_UNSUPPORTED;
    private static final int UNKNOWN = QueueFamilySelection.PRESENT_UNKNOWN;

    /** (a) The first candidate can present: the selection is exactly the historical first fit. */
    @Test
    void firstCandidateCanPresentKeepsTheHistoricalChoice() {
        assertEquals(0, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{YES, YES}));
        // A non-qualifying family in front does not become the choice for presenting.
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{VK_QUEUE_COMPUTE_BIT, GT}, new int[]{1, 1}, new int[]{YES, YES}));
    }

    /** Unprobed selection (no surface to ask) reproduces the historical first fit bit for bit. */
    @Test
    void unprobedSelectionIsTheHistoricalFirstFit() {
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{VK_QUEUE_GRAPHICS_BIT, GT, GT}, new int[]{1, 1, 2}, null));
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(
                new int[]{VK_QUEUE_COMPUTE_BIT}, new int[]{1}, null));
        // An all-unknown probe result is the same statement as no probe.
        assertEquals(0, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT}, new int[]{1}, new int[]{UNKNOWN}));
    }

    /** (b) The first queue cannot present but a later family on the same device can: the later family. */
    @Test
    void laterFamilyOnTheSameDeviceWinsWhenTheFirstCannotPresent() {
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{NO, YES}));
        assertEquals(2, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT, GT}, new int[]{1, 1, 1}, new int[]{NO, NO, YES}));
    }

    /** (c) The first device cannot present at all: the scan falls to the next device. */
    @Test
    void deviceScanFallsToTheNextDeviceWhenTheFirstCannotPresentAtAll() {
        int[][] deviceFlags = {{GT, GT}, {GT}};
        int[][] deviceCounts = {{1, 1}, {1}};
        int[][] devicePresent = {{NO, NO}, {YES}};
        int chosenDevice = -1;
        int chosenFamily = -1;
        for (int d = 0; d < deviceFlags.length; d++) {
            int family = QueueFamilySelection.chooseQueueFamily(
                    deviceFlags[d], deviceCounts[d], devicePresent[d]);
            if (family >= 0) {
                chosenDevice = d;
                chosenFamily = family;
                break;
            }
        }
        assertEquals(1, chosenDevice);
        assertEquals(0, chosenFamily);
    }

    /** (d) Nothing enumerated can present: every device reports no choice, which is the counted refusal. */
    @Test
    void nothingCanPresentLeavesNoChoiceOnAnyDevice() {
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT}, new int[]{1}, new int[]{NO}));
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{NO, NO}));
    }

    /** The capability half is not negotiable: presenting never rescues a family that cannot do the work. */
    @Test
    void presentNeverRescuesAnUnqualifiedFamily() {
        // A graphics-only family that presents loses to a graphics+transfer family never probed.
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{VK_QUEUE_GRAPHICS_BIT, GT}, new int[]{1, 1}, new int[]{YES, UNKNOWN}));
        // A family with no queues is not a family, however the probe answers.
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT}, new int[]{0}, new int[]{YES}));
    }

    /** A definite "cannot present" ranks below "not asked": a failed query is not evidence against. */
    @Test
    void unknownPresentRanksAboveProbedUnsupported() {
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{NO, UNKNOWN}));
    }
}
