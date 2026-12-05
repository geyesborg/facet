package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_PHYSICAL_DEVICE_TYPE_CPU;
import static org.lwjgl.vulkan.VK10.VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU;
import static org.lwjgl.vulkan.VK10.VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU;
import static org.lwjgl.vulkan.VK10.VK_PHYSICAL_DEVICE_TYPE_OTHER;
import static org.lwjgl.vulkan.VK10.VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU;

/**
 * The K3 retreat contracts (governing plan section 5.4, Gate G2-31): the trigger
 * fired at the first remeasure on UHD 630 (the S1_cull_lightgrid + S3_hiz
 * non-overlapping steady sum of about 1.11 ms against the 0.60 ms line), so on
 * integrated GPUs the Lane 1 GPU cull dispatch and the Hi-Z build default off and
 * the CPU visible-set path carries the frame. The retreat is a default, not a
 * removal: the explicit properties keep winning in both directions, every other
 * device type follows the pack axis added by GPUCULL-STATIC-2026-12-05
 * (pack active -> on, vanilla -> off), the CPU fallback the dispatch
 * disarms to stays wired, and both K3 readout spans (S1_cull_lightgrid /
 * S3_hiz) keep their seats so the post-retreat remeasure can still read them.
 * The frontend seats are device-bound, so the wiring is pinned by source
 * contracts in the shape TimestampSlotDisciplineContractTest established; the
 * resolution rule itself is a pure function and is exercised directly.
 */
class K3RetreatContractTest {

    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";
    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String COORDINATOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    /** The method body window starting at the given signature text. */
    private static String window(String text, String signature, int length) {
        int at = text.indexOf(signature);
        assertTrue(at >= 0, "signature not found: " + signature);
        return text.substring(at, Math.min(text.length(), at + length));
    }

    /** Every device class the resolution distinguishes, including unreported. */
    private static final int[] DEVICE_TYPES = {
            VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU,
            VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU,
            VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU,
            VK_PHYSICAL_DEVICE_TYPE_CPU,
            VK_PHYSICAL_DEVICE_TYPE_OTHER,
            -1,
    };

    /**
     * The full resolution matrix (device type x pack active x explicit),
     * restated independently of the implementation: an explicit property
     * wins in both directions; without one, an integrated GPU is off (the
     * K3 retreat) regardless of the pack axis; every other device class
     * follows the pack axis (pack active -> on, vanilla -> off).
     */
    @Test
    void resolutionMatrixIsFullyPinned() {
        String[] explicits = {null, "true", "false"};
        for (int deviceType : DEVICE_TYPES) {
            for (boolean packActive : new boolean[]{false, true}) {
                for (String explicit : explicits) {
                    boolean expected = explicit != null
                            ? Boolean.parseBoolean(explicit)
                            : deviceType != VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU && packActive;
                    boolean actual = Lane1TerrainFrontend.facet$gpuFeatureDefault(explicit, deviceType, packActive);
                    if (expected) {
                        assertTrue(actual, "deviceType=" + deviceType + " packActive=" + packActive
                                + " explicit=" + explicit);
                    } else {
                        assertFalse(actual, "deviceType=" + deviceType + " packActive=" + packActive
                                + " explicit=" + explicit);
                    }
                }
            }
        }
    }

    @Test
    void gpuFeaturesDefaultOffOnlyOnIntegratedGpus() {
        assertFalse(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU, true),
                "the K3 retreat: an integrated GPU defaults the GPU cull / Hi-Z off even with a pack active");
        assertFalse(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU, false));
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU, true));
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU, true));
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, VK_PHYSICAL_DEVICE_TYPE_CPU, true),
                "only the integrated class retreats; a CPU-type device is not the measured seat");
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, VK_PHYSICAL_DEVICE_TYPE_OTHER, true));
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, -1, true),
                "an unreported device type follows the pack axis like every non-integrated class");
    }

    @Test
    void vanillaDefaultsOffPackDefaultsOnOutsideIntegrated() {
        // GPUCULL-STATIC-2026-12-05: the cull's fixed machinery cost only pays
        // back under pack draw weight; a vanilla frame defaults the GPU path off.
        for (int deviceType : DEVICE_TYPES) {
            if (deviceType == VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU) {
                continue;
            }
            assertFalse(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, deviceType, false),
                    "vanilla defaults off on deviceType=" + deviceType);
            assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault(null, deviceType, true),
                    "an active pack defaults on on deviceType=" + deviceType);
        }
    }

    @Test
    void explicitPropertyWinsInBothDirections() {
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault("true", VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU, false),
                "an explicit on re-arms the GPU path on an integrated GPU (measurement legs rely on it)");
        assertFalse(Lane1TerrainFrontend.facet$gpuFeatureDefault("false", VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU, true),
                "an explicit off still disables the GPU path on a discrete GPU even with a pack active");
        assertFalse(Lane1TerrainFrontend.facet$gpuFeatureDefault("false", VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU, true));
        assertTrue(Lane1TerrainFrontend.facet$gpuFeatureDefault("true", VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU, false),
                "an explicit on re-arms the GPU path for a vanilla frame on a discrete GPU");
    }

    @Test
    void constructorResolvesBothSwitchesThroughTheDeviceRule() throws IOException {
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains(
                        "facet$gpuFeatureDefault(System.getProperty(\"facet.lane1.gpuCull\"),"),
                "gpuCull resolves through the K3 device rule, not an unconditional default");
        assertTrue(frontend.contains(
                        "facet$gpuFeatureDefault(System.getProperty(\"facet.lane1.hiZ\"),"),
                "hiZ resolves through the K3 device rule now that Everything Culling consumes it");
        assertTrue(frontend.contains("context.deviceType()"),
                "the resolution reads the selected device's type from the context");
        assertTrue(frontend.contains("ShaderPackRuntime.builtInPackActive()"),
                "the resolution reads the pack-active axis from the published pack state");
        assertTrue(frontend.contains("context.deviceType(), packActive);"),
                "both switches resolve with the same pack-active snapshot, so the Hi-Z default tracks gpuCull");
        assertFalse(frontend.contains("System.getProperty(\"facet.lane1.gpuCull\", \"true\")"),
                "the pre-retreat unconditional-on static default is gone");
        assertFalse(frontend.contains("System.getProperty(\"facet.lane1.hiZ\", \"true\")"),
                "the pre-retreat unconditional-on static default is gone");
        assertTrue(read(CONTEXT).contains("public int deviceType()"),
                "the context exposes the matched device type the resolution reads");
    }

    @Test
    void retreatKeepsTheCpuFallbackAndBothReadoutSeats() throws IOException {
        String frontend = read(FRONTEND);
        // The window grew past 400 when A-9 (q-facet-v040-0153) put its indirect-count
        // guard comment and condition ahead of the disarm call; the seat itself is
        // unchanged (the guard still disarms to the CPU visible-set path first).
        String cull = window(frontend, "public synchronized void recordCullDispatch", 1000);
        assertTrue(cull.contains("drawStage.disarmIndirect();"),
                "with the cull off, the dispatch seat still disarms to the CPU visible-set path");
        String hiZ = window(frontend, "public synchronized LongConsumer recordHiZBuild", 400);
        assertTrue(hiZ.contains("if (!this.hiZ"),
                "the Hi-Z build still early-returns on its switch, so the S3 span reads zero instead of vanishing");
        assertTrue(frontend.contains("recordTerrainPassIndirect") && frontend.contains("recordTerrainPass"),
                "both draw seats (GPU indirect and CPU visible-set) stay wired");
        assertTrue(read(ADAPTER).contains("\"S1_cull_lightgrid\""),
                "the S1 readout seat survives the retreat (the post-retreat remeasure reads it)");
        assertTrue(read(COORDINATOR).contains("\"S3_hiz\""),
                "the S3 readout seat survives the retreat (the post-retreat remeasure reads it)");
    }
}
