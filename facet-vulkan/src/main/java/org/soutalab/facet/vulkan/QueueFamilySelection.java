package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_QUEUE_GRAPHICS_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_TRANSFER_BIT;

/**
 * The one queue-family choice every device-selection path in this package makes (BH-19).
 * <p>
 * The rule a family must satisfy has two halves. The capability half is the historical one, unchanged: the
 * family carries both {@link VK_QUEUE_GRAPHICS_BIT} and {@link VK_QUEUE_TRANSFER_BIT} and reports at least
 * one queue, because the renderer submits transfers on the same queue it records graphics work for. The
 * present half is what BH-19 adds: when present support for the target surface has actually been probed,
 * a family the probe says cannot present is passed over for a later family that can, instead of being
 * chosen and refused at swapchain construction time, when nothing can be re-chosen any more.
 * <p>
 * Present knowledge is tri-state per family ({@link #PRESENT_SUPPORTED}, {@link #PRESENT_UNSUPPORTED},
 * {@link #PRESENT_UNKNOWN}) because not every selection path has a surface to probe with: the bootstrap
 * contract probe and any headless context have none, and for them {@code null} (or an all-unknown array)
 * means "not probed", which must reproduce the historical first-fit result exactly. A probed-unsupported
 * family ranks below even an unknown one: a failed or unasked query is not evidence against a family,
 * while a driver's own "no" is.
 */
final class QueueFamilySelection {
    /** Present support was not probed for this family (no surface, or the query failed). */
    static final int PRESENT_UNKNOWN = 0;
    /** The probe reports this family can present to the target surface. */
    static final int PRESENT_SUPPORTED = 1;
    /** The probe reports this family cannot present to the target surface. */
    static final int PRESENT_UNSUPPORTED = 2;

    private QueueFamilySelection() {
    }

    /**
     * Chooses the queue family for one physical device.
     *
     * @param queueFlags     {@code VkQueueFamilyProperties.queueFlags()} per family, in enumeration order
     * @param queueCounts    {@code VkQueueFamilyProperties.queueCount()} per family
     * @param presentSupport per-family present knowledge, or {@code null} when present support was not
     *                       probed (the historical first-fit choice is then reproduced exactly)
     * @return the chosen family index, or {@code -1} when no family qualifies - which, under a probe,
     *         means every graphics+transfer family was reported unable to present
     */
    static int chooseQueueFamily(int[] queueFlags, int[] queueCounts, int[] presentSupport) {
        int firstUnknown = -1;
        for (int i = 0; i < queueFlags.length; i++) {
            if (!qualifies(queueFlags[i], queueCounts[i])) {
                continue;
            }
            int present = presentSupport == null ? PRESENT_UNKNOWN : presentSupport[i];
            if (present == PRESENT_SUPPORTED) {
                return i;
            }
            if (present == PRESENT_UNKNOWN && firstUnknown < 0) {
                firstUnknown = i;
            }
        }
        return firstUnknown;
    }

    /** The capability half of the rule, shared by every caller: graphics and transfer, at least one queue. */
    static boolean qualifies(int queueFlags, int queueCount) {
        return (queueFlags & VK_QUEUE_GRAPHICS_BIT) != 0
                && (queueFlags & VK_QUEUE_TRANSFER_BIT) != 0
                && queueCount > 0;
    }
}
