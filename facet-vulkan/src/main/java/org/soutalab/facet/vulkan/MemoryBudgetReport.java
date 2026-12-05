package org.soutalab.facet.vulkan;

import java.util.Locale;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryBudgetPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties2;
import org.soutalab.facet.harness.HarnessConfig;

import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceMemoryProperties2;

/**
 * The {@code VK_EXT_memory_budget} instrument (item q-facet-v040-0302, R1): what the driver itself says
 * each memory heap is using ({@code heapUsage}) against what it budgets for this process
 * ({@code heapBudget}), printed as one window line every {@value #EVERY_FRAME} frames.
 *
 * <p>The line is per-scene by construction: a leg runs one scene, the harness names it
 * ({@code scene} in the harness properties, {@code unknown} outside a leg), and the line carries that
 * name, so the heap picture of the terrain scene, the pack scene and the fly scene land in the log as
 * separate, greppable rows instead of one blended number. Collection is opt-in
 * ({@code -Dfacet.vulkan.memoryBudget=true} or the harness key {@code memoryBudget=true} - the harness
 * route exists because the relauncher does not forward {@code -D} flags to the game JVM, the failure
 * {@link GpuPassTimingReport} documents); with the switch off, or on a device that does not advertise
 * the extension, no query is issued and the shipping path is unchanged. The device extension itself is
 * enabled at device creation whenever advertised (see {@code VulkanContext}), because the budget query
 * is only valid on a device created with it.
 *
 * <p>This class owns the instrument's shape the way {@link TerrainStatisticsReport} owns the terrain
 * statistics': the query, the decode and both printed forms. A budget of 0 is the extension's own
 * "no budget known" answer and is printed as {@code budget=unknown}, never as a fraction.
 */
public final class MemoryBudgetReport {

    /** How often the window line is printed, in frames - the terrain statistics' cadence. */
    public static final int EVERY_FRAME = 200;

    /** Vulkan's own cap on memory heaps ({@code VK_MAX_MEMORY_HEAPS}). */
    public static final int MAX_HEAPS = 16;

    private static final boolean ENABLED =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.vulkan.memoryBudget")
                    || HarnessConfig.bool("memoryBudget", false);

    private MemoryBudgetReport() {
    }

    /** {@return whether the instrument collects}, which is also when its query is issued. */
    public static boolean enabled() {
        return ENABLED;
    }

    /** {@return whether a window line is due at this frame}. */
    public static boolean windowDue(long frameId) {
        return ENABLED && frameId > 0L && frameId % EVERY_FRAME == 0L;
    }

    /** {@return the scene label the harness gave this run}, or {@code unknown} outside a leg. */
    public static String scene() {
        return HarnessConfig.string("scene", "unknown");
    }

    /**
     * {@return usage as a fraction of budget}, or {@code -1.0} when the budget is 0 - the extension's
     * "no budget known" answer, which must not be read as an empty or a full heap.
     */
    public static double usageFraction(long usage, long budget) {
        return budget <= 0L ? -1.0 : (double) usage / (double) budget;
    }

    /**
     * Queries the driver's current per-heap usage and budget.
     *
     * @param physicalDevice the physical device the logical device was created from
     * @return {@code [usage[], budget[]]} sized to the device's heap count, or {@code null} when the
     *         chained budget struct came back empty (no heaps reported)
     */
    public static long[][] query(VkPhysicalDevice physicalDevice) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceMemoryBudgetPropertiesEXT budget =
                    VkPhysicalDeviceMemoryBudgetPropertiesEXT.calloc(stack).sType$Default();
            VkPhysicalDeviceMemoryProperties2 properties =
                    VkPhysicalDeviceMemoryProperties2.calloc(stack).sType$Default();
            properties.pNext(budget.address());
            vkGetPhysicalDeviceMemoryProperties2(physicalDevice, properties);
            int heaps = properties.memoryProperties().memoryHeapCount();
            if (heaps <= 0 || heaps > MAX_HEAPS) {
                return null;
            }
            long[] usage = new long[heaps];
            long[] budgetBytes = new long[heaps];
            for (int i = 0; i < heaps; i++) {
                usage[i] = budget.heapUsage(i);
                budgetBytes[i] = budget.heapBudget(i);
            }
            return new long[][] {usage, budgetBytes};
        }
    }

    /**
     * Prints the window line when due; the caller needs no format knowledge of its own.
     *
     * @param frameId        the frame the line describes
     * @param physicalDevice the physical device to query
     * @param supported      whether the device was created with {@code VK_EXT_memory_budget} enabled;
     *                       when false the line still prints once per window with
     *                       {@code supported=false}, so a silent instrument is never read as an empty heap
     */
    public static void printIfDue(long frameId, VkPhysicalDevice physicalDevice, boolean supported) {
        if (!windowDue(frameId)) {
            return;
        }
        if (!supported || physicalDevice == null) {
            System.out.println("[Facet] FACET_MEMORY_BUDGET frame=" + frameId + " scene=" + scene()
                    + " supported=false");
            return;
        }
        long[][] snapshot = query(physicalDevice);
        if (snapshot == null) {
            System.out.println("[Facet] FACET_MEMORY_BUDGET frame=" + frameId + " scene=" + scene()
                    + " supported=true heaps=0");
            return;
        }
        System.out.println("[Facet] FACET_MEMORY_BUDGET " + formatWindow(frameId, scene(), snapshot[0], snapshot[1]));
    }

    /** The window line's body: one bracket per heap, usage and budget in MiB plus the used fraction. */
    public static String formatWindow(long frameId, String scene, long[] usage, long[] budget) {
        StringBuilder line = new StringBuilder(192);
        line.append("frame=").append(frameId).append(" scene=").append(scene)
                .append(" supported=true heaps=").append(usage.length);
        for (int i = 0; i < usage.length; i++) {
            line.append(' ').append("heap").append(i).append('[')
                    .append("usageMiB=").append(mib(usage[i]))
                    .append(" budgetMiB=").append(budget[i] <= 0L ? "unknown" : mib(budget[i]))
                    .append(" usedFraction=")
                    .append(budget[i] <= 0L ? "unknown"
                            : String.format(Locale.ROOT, "%.3f", usageFraction(usage[i], budget[i])))
                    .append(']');
        }
        return line.toString();
    }

    private static String mib(long bytes) {
        return String.format(Locale.ROOT, "%.1f", (double) bytes / (1024.0 * 1024.0));
    }
}
