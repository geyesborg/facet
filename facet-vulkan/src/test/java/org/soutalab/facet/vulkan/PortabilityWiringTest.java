package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the MO-1 macOS startup path (ruling: option B - startup passes, drawing stays
 * unverified). The rules themselves are pinned as pure functions in
 * {@link PresentationInstanceExtensionsTest}; these pins hold the wiring that feeds them: the instance
 * selection is consulted with the platform answer and its create flags are derived from the enabled
 * list, the device creation gates the portability subset on the advertised set, the swapchain's macOS
 * branch names the metal-surface requirement instead of an opaque SDL error, and the device bootstrap
 * reports its FD-stated interop contract as not applicable on macOS. The mechanisms live inside
 * device-bound methods, so - like {@link AtlasWriteJournalWiringTest} - these pins are by source shape.
 */
class PortabilityWiringTest {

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
    void instanceCreationConsultsThePlatformAndDerivesItsFlagsFromTheEnabledList() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("boolean android = androidRuntime();"),
                "createInstance must take the Android answer once, for the selection and the"
                        + " FACET_INSTANCE_EXTENSIONS line alike");
        assertTrue(source.contains("presentationInstanceExtensions(available,\n"
                + "                    isMacintosh(System.getProperty(\"os.name\", \"\")), android)"),
                "createInstance must pass the platform answer into the extension selection");
        assertTrue(source.contains("createInfo.flags(instanceCreateFlags(enabledInstanceExtensions))"),
                "createInstance must derive its flags from the enabled extension list");
    }

    @Test
    void deviceCreationGatesThePortabilitySubsetOnTheAdvertisedSet() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("if (portabilitySubsetRequired(advertised)) {"),
                "createLogicalDevice must gate VK_KHR_portability_subset on the advertised set");
    }

    @Test
    void swapchainMacBranchNamesTheMetalSurfaceRequirement() throws IOException {
        String source = read(SWAPCHAIN);
        assertTrue(source.contains("compositor.equalsIgnoreCase(\"COCOA\")"),
                "the SDL surface path must carry an explicit macOS branch");
        assertTrue(source.contains("macOS presentation requires enabled VK_KHR_surface and "
                + "\"\n                                + \"VK_EXT_metal_surface instance extensions\""),
                "the macOS branch must name the missing instance extensions as its failure reason");
    }

    @Test
    void bootstrapReportsTheInteropContractAsNotApplicableOnMac() throws IOException {
        String source = read(BOOTSTRAP);
        assertTrue(source.contains("VulkanContext.isMacintosh(System.getProperty(\"os.name\", \"\"))"),
                "the bootstrap must consult the platform before inspecting devices");
        assertTrue(source.contains("report.interopContractApplicable = false;"),
                "the bootstrap must mark the interop contract not applicable on macOS");
        assertTrue(source.contains("report.status = \"NOT_APPLICABLE\";"),
                "finish must map a not-applicable contract to the NOT_APPLICABLE status");
    }
}
