package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_QUEUE_COMPUTE_BIT;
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
     *         <p>
     *         The arrays are read the way {@link #chooseDedicatedComputeQueueFamily} reads its pair:
     *         a {@code null} flags or counts array chooses nothing, and only the families both arrays
     *         describe are candidates. A family past the end of {@code presentSupport}, or carrying a
     *         value outside the tri-state, was not probed either way, so it reads as
     *         {@link #PRESENT_UNKNOWN} rather than as a driver's "no".
     */
    static int chooseQueueFamily(int[] queueFlags, int[] queueCounts, int[] presentSupport) {
        if (queueFlags == null || queueCounts == null) {
            return -1;
        }
        int len = Math.min(queueFlags.length, queueCounts.length);
        int firstUnknown = -1;
        for (int i = 0; i < len; i++) {
            if (!qualifies(queueFlags[i], queueCounts[i])) {
                continue;
            }
            int present = presentSupport == null || i >= presentSupport.length
                    ? PRESENT_UNKNOWN : presentSupport[i];
            if (present == PRESENT_SUPPORTED) {
                return i;
            }
            if (present != PRESENT_UNSUPPORTED && firstUnknown < 0) {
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

    /**
     * Chooses a dedicated compute-only queue family for Async Compute (v0.4.1 #10b), or {@code -1}
     * when the device exposes no dedicated compute engine.
     * <p>
     * A qualifying family must:
     * <ul>
     *   <li>differ from {@code graphicsFamilyIndex},</li>
     *   <li>carry {@link VK_QUEUE_COMPUTE_BIT} and NOT {@link VK_QUEUE_GRAPHICS_BIT} (so single-family
     *       devices like Intel UHD 630 / HD 620 / ARM Mali r49p1 stay on the zero-overhead single-queue
     *       path, while AMD RADV Navi 24 / RX 6400 selects its ACE compute family), and</li>
     *   <li>report {@code queueCount > 0}.</li>
     * </ul>
     * Among qualifying families, one that also advertises {@link VK_QUEUE_TRANSFER_BIT} is preferred.
     */
    static int chooseDedicatedComputeQueueFamily(int[] queueFlags, int[] queueCounts, int graphicsFamilyIndex) {
        if (queueFlags == null || queueCounts == null) {
            return -1;
        }
        int len = Math.min(queueFlags.length, queueCounts.length);
        int firstComputeOnly = -1;
        for (int i = 0; i < len; i++) {
            if (i == graphicsFamilyIndex || queueCounts[i] <= 0) {
                continue;
            }
            int flags = queueFlags[i];
            boolean hasCompute = (flags & VK_QUEUE_COMPUTE_BIT) != 0;
            boolean hasGraphics = (flags & VK_QUEUE_GRAPHICS_BIT) != 0;
            if (!hasCompute || hasGraphics) {
                continue;
            }
            if ((flags & VK_QUEUE_TRANSFER_BIT) != 0) {
                return i;
            }
            if (firstComputeOnly < 0) {
                firstComputeOnly = i;
            }
        }
        return firstComputeOnly;
    }

    /**
     * Parses the {@code facet.vulkan.asyncCompute} probe flag value. Default (null or empty) is
     * enabled; explicit {@code false} / {@code off} / {@code 0} forces the single-queue fallback
     * for A/B paired KPI benchmarking.
     */
    static boolean isAsyncComputeEnabledFlag(String probeValue) {
        if (probeValue == null) {
            return true;
        }
        String trimmed = asciiTrim(probeValue);
        if (trimmed.isEmpty()) {
            return true;
        }
        return !(asciiEqualsIgnoreCase("false", trimmed)
                || asciiEqualsIgnoreCase("off", trimmed)
                || "0".equals(trimmed));
    }

    /**
     * Compatibility guard deciding whether a logical device should activate a dedicated async compute
     * queue or fall back to the single graphics queue.
     */
    static boolean shouldUseDedicatedCompute(int dedicatedComputeFamily,
            boolean timelineSemaphoreSupported, String probeValue) {
        return dedicatedComputeFamily >= 0
                && timelineSemaphoreSupported
                && isAsyncComputeEnabledFlag(probeValue);
    }

    /** Human-readable reason string for the {@code FACET_ASYNC_COMPUTE} startup diagnostic line. */
    static String asyncComputeFallbackReason(int dedicatedComputeFamily,
            boolean timelineSemaphoreSupported, String probeValue) {
        if (!isAsyncComputeEnabledFlag(probeValue)) {
            return "disabled-by-flag";
        }
        if (dedicatedComputeFamily < 0) {
            return "no-dedicated-compute-family";
        }
        if (!timelineSemaphoreSupported) {
            return "no-timeline-semaphore";
        }
        return "dedicated";
    }

    /**
     * ASCII case-insensitive comparison only: {@code String.equalsIgnoreCase}
     * also folds Unicode case, so a long-s spelling (fal + U+017F + e) canonicalised
     * to {@code false} and disabled async compute instead of reading
     * unrecognised like any mistyped A/B arm, the same literal-name rule the
     * ASCII trim below applies to pads.
     */
    private static boolean asciiEqualsIgnoreCase(String expected, String value) {
        if (expected.length() != value.length()) {
            return false;
        }
        for (int i = 0; i < expected.length(); i++) {
            char a = expected.charAt(i);
            char b = value.charAt(i);
            if (a >= 'A' && a <= 'Z') {
                a += 'a' - 'A';
            }
            if (b >= 'A' && b <= 'Z') {
                b += 'a' - 'A';
            }
            if (a != b) {
                return false;
            }
        }
        return true;
    }

    /** Trims ASCII whitespace only, so a control pad stays attached and the value misses like an em-space pad. */
    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }
}
