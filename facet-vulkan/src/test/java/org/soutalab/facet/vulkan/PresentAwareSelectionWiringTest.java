package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BH-19 wiring pins: the pure policy in {@link PresentAwareSelectionContractTest} only matters if the
 * real selection paths consult it. These pins hold the wiring by source shape, in the manner of
 * {@link PortabilityWiringTest}: selection opens a probe surface through the swapchain's own dispatch,
 * the device loop passes over probed non-presenting candidates, device creation chooses through the
 * policy, the bootstrap delegates in its unprobed form, and the swapchain's build-time check remains
 * as the guard for contexts that could not probe.
 */
class PresentAwareSelectionWiringTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";
    private static final String SWAPCHAIN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java";
    private static final String BOOTSTRAP =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBootstrap.java";

    private static String read(String repoRelative) throws IOException {
        // Windows checkouts hand the file back with CRLF endings; the pins are written against LF.
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void selectionOpensAProbeSurfaceThroughTheSwapchainDispatch() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("VulkanSwapchain.createProbeSurface(this, window, reasons)"),
                "initialize must open the BH-19 probe through the swapchain's surface dispatch");
        assertTrue(source.contains("VulkanSwapchain.currentWindowHandle()"),
                "the probe window must be the present path's window resolution");
        assertTrue(source.contains("vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, this.presentProbeSurface, supported)"),
                "the probe must read surface support per queue family");
    }

    @Test
    void deviceLoopAndDeviceCreationConsultThePolicy() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("QueueFamilySelection.chooseQueueFamily(queueProbe.flags, queueProbe.counts,"),
                "matchPhysicalDevice must fold the probe answers into candidate choice");
        assertTrue(source.contains("this.skippedForPresentSupport.add(properties.properties().deviceNameString())"),
                "a passed-over non-presenting candidate must be named in the skip record");
        assertTrue(source.contains(
                "QueueFamilySelection.chooseQueueFamily(queueFlags, queueCounts, presentSupport)"),
                "createLogicalDevice must choose the queue family through the policy");
        assertTrue(source.contains("notePresentSelectionRefusal("),
                "a selection with no present-capable candidate must be a counted BH-19 refusal");
    }

    @Test
    void bootstrapDelegatesInItsUnprobedForm() throws IOException {
        String source = read(BOOTSTRAP);
        assertTrue(source.contains("QueueFamilySelection.chooseQueueFamily(queueFlags, queueCounts, null)"),
                "the surfaceless bootstrap must delegate with present support unprobed");
    }

    @Test
    void swapchainBuildTimeCheckRemainsTheGuardForUnprobedContexts() throws IOException {
        String source = read(SWAPCHAIN);
        assertTrue(source.contains(
                "vkGetPhysicalDeviceSurfaceSupportKHR(context.physicalDevice(),"),
                "buildForSurface must keep its build-time present check");
        assertTrue(source.contains("static void notePresentSupportRefusal()"),
                "the BH-19 refusal counter must have the shared incrementer both seats count into");
        assertTrue(source.contains("static long createProbeSurface(VulkanContext context, long window, List<String> reasons)"),
                "the probe entry must exist beside the dispatch it reuses");
    }
}
