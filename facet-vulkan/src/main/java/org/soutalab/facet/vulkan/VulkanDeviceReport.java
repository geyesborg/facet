package org.soutalab.facet.vulkan;

import java.util.ArrayList;
import java.util.List;

/** Result of the P3 device bootstrap. A created device is not a renderer: no terrain is uploaded or drawn. */
public final class VulkanDeviceReport {
    public final int schemaVersion = 1;
    public final String scope = "device-bootstrap-only";
    /**
     * The terrain backend this process is actually running, filled in by the caller that has a running client
     * ({@code /facet vulkan}) and left at {@code unknown} by the bootstrap itself.
     * <p>
     * These two fields used to be compile-time constants - {@code "opengl"} and {@code false} - so the report stated the
     * opposite of the truth in a GL-less run where the native renderer was drawing the world (measured: the 268-mod E2E
     * leg's {@code facet-vulkan-device.json} said {@code effectiveTerrainBackend=opengl} while the same run's
     * renderer reported {@code FACET_NATIVE_DEVICE name="AMD Radeon RX 6400"} and presented a world frame). A device
     * bootstrap cannot know this, so it no longer claims to: {@link #terrainBackendSource} says where the value came
     * from, and the acceptance fixture now checks the report against the live backend instead of against a constant.
     */
    public String effectiveTerrainBackend = "unknown";
    public boolean nativeTerrainImplemented = false;
    /** Where {@link #effectiveTerrainBackend} came from, so a default is never read as an observation. */
    public String terrainBackendSource = "not observed by the device bootstrap";
    public String status = "UNSUPPORTED_OR_UNAVAILABLE";
    /**
     * Whether the interop contract this bootstrap verifies applies to the platform at all. The contract
     * is stated in opaque-FD terms (VK_KHR_external_memory_fd / VK_KHR_external_semaphore_fd), which are
     * Linux handle concepts; on macOS there is no FD form of the question, so the bootstrap reports the
     * contract as not applicable (status {@code NOT_APPLICABLE}) instead of failing every device against
     * a contract that cannot be asked there. Whether the renderer draws on such a platform is a separate,
     * unverified question - this field says nothing about it.
     */
    public boolean interopContractApplicable = true;
    public String lwjglVersion;
    public String loaderVersion;
    public OpenGl openGl;
    public Contract requiredContract = new Contract();
    public MatchedDevice matched;
    public boolean logicalDeviceCreated;
    public final List<String> reasons = new ArrayList<String>();
    public final List<String> warnings = new ArrayList<String>();

    public static final class OpenGl {
        public String vendor;
        public String renderer;
        public String version;
        public String driverUuid;
        public final List<String> deviceUuids = new ArrayList<String>();
        public boolean memoryObjectFd;
        public boolean semaphoreFd;
    }

    /** The interop contract already proven on both target GPUs in P1b. */
    public static final class Contract {
        public final String colorFormat = "R8G8B8A8_UNORM";
        /**
         * The depth format the device actually chose, read from the one chooser rather than restated:
         * the stencil-bearing preference (D32_SFLOAT_S8_UINT first) is what both fixture GPUs settle
         * on, and a hardcoded name would keep claiming the old format after the choice moved. Before
         * any device has chosen, the chooser's own answer - "unresolved" - is what this reports.
         */
        public final String depthFormat = VulkanDepthFormat.chosenName();
        public final int samples = 1;
        public final String[] deviceExtensions = {
                "VK_KHR_external_memory_fd",
                "VK_KHR_external_semaphore_fd",
        };
        public final String[] semaphoreDirections = {"import", "export"};
        public final int apiVersionMajor = 1;
        public final int apiVersionMinor = 3;
    }

    public static final class MatchedDevice {
        public String name;
        public String deviceUuid;
        public String driverUuid;
        public String apiVersion;
        public int deviceType;
        public String deviceTypeName;
        public boolean uuidMatchesOpenGl;
        public boolean driverUuidMatchesOpenGl;
        public int queueFamilyIndex = -1;
        public int queueCount;
        public boolean graphicsQueue;
        public boolean transferQueue;
        public boolean externalMemoryFd;
        public boolean externalSemaphoreFd;
        public boolean binarySemaphoreImportable;
        public boolean binarySemaphoreExportable;
        public boolean colorImportable;
        public boolean depthImportable;
        public boolean dedicatedAllocationRequired;
        /** Vulkan 1.3 core features the v0.4.0 HAL is built on; both are part of the contract. */
        public boolean dynamicRendering;
        public boolean synchronization2;
        public final List<String> enabledExtensions = new ArrayList<String>();
        public final List<String> missingExtensions = new ArrayList<String>();
    }
}
