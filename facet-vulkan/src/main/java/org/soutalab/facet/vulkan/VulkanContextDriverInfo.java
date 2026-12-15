package org.soutalab.facet.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRDriverProperties;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceDriverProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;

import static org.lwjgl.vulkan.VK10.VK_VERSION_MAJOR;
import static org.lwjgl.vulkan.VK10.VK_VERSION_MINOR;
import static org.lwjgl.vulkan.VK10.VK_VERSION_PATCH;
import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceProperties2;

/**
 * Driver-info state split out of {@link VulkanContext} (issue #449): the live
 * rendering device's driver identity (task-46), queried once by
 * {@link #report} and read through the accessors. {@code VulkanContext} keeps
 * delegating public accessors so every existing caller is unchanged.
 */
final class VulkanContextDriverInfo {

    private VulkanContextDriverInfo() {
    }

    private static String versionString(int version) {
        return VK_VERSION_MAJOR(version) + "." + VK_VERSION_MINOR(version) + "." + VK_VERSION_PATCH(version);
    }

    // ---- what is rendering right now: the real driver, from the device that renders (task-46) ----------------

    /** The rendering device's own identity, queried once and named in one line. "unavailable" when it cannot be. */
    private static volatile String driverLine = "unavailable";
    /** Vulkan loader version, queried once and guarded: a missing loader must not break a support line. */
    private static volatile String loaderVersion = "unqueried";
    private static volatile String driverName = "unavailable";
    /** The {@code VkDriverId} of the live device, or -1 before {@code reportDriverInfo} has run. */
    private static volatile int driverId = -1;
    private static volatile String driverVersion = "unavailable";
    private static volatile String deviceLine = "unavailable";

    /**
     * {@return the driver-info summary} - the values behind F3 and {@code GL_RENDERER}: device name, uuid, device
     * type, Vulkan API version and the driver's own {@code driverName}/{@code driverID}/{@code driverInfo}/
     * {@code driverVersion} from {@code VkPhysicalDeviceDriverProperties}, taken from the physical device this
     * context actually created a logical device from.
     * <p>
     * This is deliberately not the GL bootstrap probe's {@code glRenderer}/{@code vulkanDevice}: that probe answers a
     * different and earlier question (which GL identity exists and what may be shared with it by fd) and the plan
     * records that its result must not be read as the live renderer's state. The authoritative line for "what renders
     * now" is {@code FACET_DRIVER_INFO} below, printed from the live context.
     */
    static String driverSummary() {
        return driverLine;
    }

    /** {@return the driver's own name} ({@code driverName}), or "unavailable". */
    static String driverName() {
        return driverName;
    }

    /** {@return the live device's {@code VkDriverId}, or -1 before the driver info has been queried}. */
    static int driverId() {
        return driverId;
    }

    /** {@return whether the live device is driven by Mesa AMD RADV ({@code VK_DRIVER_ID_MESA_RADV_KHR})}. */
    static boolean isRadvDriver() {
        return driverId == KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR;
    }

    /** {@return the rendering device and its API version}, or "unavailable". */
    static String deviceSummary() {
        return deviceLine;
    }

    /**
     * {@return the Vulkan loader's version, or "unavailable"}.
     * <p>
     * Queried through {@code VK.getInstanceVersionSupported()}, which loads the loader but creates no instance, device
     * or swapchain - the F3 section must be able to name the loader without initialising Vulkan. Cached, and every
     * failure (no native loader, no bindings) answers "unavailable" rather than throwing into a support line.
     */
    static String loaderVersion() {
        String cached = loaderVersion;
        if (!"unqueried".equals(cached)) {
            return cached;
        }
        String resolved;
        try {
            resolved = versionString(VK.getInstanceVersionSupported());
        } catch (RuntimeException | LinkageError unavailable) {
            resolved = "unavailable";
        }
        loaderVersion = resolved;
        return resolved;
    }

    /**
     * Queries {@code VkPhysicalDeviceDriverProperties} (core in Vulkan 1.2, which this context requires) and prints
     * {@code FACET_DRIVER_INFO}. A value the driver does not fill in is reported as "unavailable" - never as a stub
     * string, because a driver string that is not the driver's own is worse than a missing one.
     */
    static void report(MemoryStack stack, VkPhysicalDevice physicalDevice, String deviceName,
            int deviceApiVersion, int deviceType, String deviceUuid) {
        String name = "unavailable";
        String info = "unavailable";
        int id = -1;
        long version = 0L;
        try {
            VkPhysicalDeviceDriverProperties driver =
                    VkPhysicalDeviceDriverProperties.calloc(stack).sType$Default();
            VkPhysicalDeviceProperties2 properties = VkPhysicalDeviceProperties2.calloc(stack).sType$Default()
                    .pNext(driver.address());
            vkGetPhysicalDeviceProperties2(physicalDevice, properties);
            if (driver.driverNameString() != null && !driver.driverNameString().isEmpty()) {
                name = driver.driverNameString();
            }
            if (driver.driverInfoString() != null && !driver.driverInfoString().isEmpty()) {
                info = driver.driverInfoString();
            }
            id = driver.driverID();
            // The version is not in this struct: it is VkPhysicalDeviceProperties.driverVersion.
            version = Integer.toUnsignedLong(properties.properties().driverVersion());
        } catch (RuntimeException | LinkageError error) {
            name = "unavailable (" + error.getClass().getSimpleName() + ")";
        }
        String versionText = decodeDriverVersion(id, version);
        driverName = name;
        driverId = id;
        driverVersion = versionText;
        deviceLine = deviceName + " api=" + VK_VERSION_MAJOR(deviceApiVersion) + "."
                + VK_VERSION_MINOR(deviceApiVersion) + " type=" + deviceType;
        driverLine = "driverName=\"" + name + "\" driverID=" + id + "(" + driverIdName(id) + ")"
                + " driverInfo=\"" + info + "\" driverVersion=" + version + "(" + versionText + ")"
                + " device=\"" + deviceName + "\" uuid=" + deviceUuid
                + " type=" + deviceType
                + " apiVersion=" + VK_VERSION_MAJOR(deviceApiVersion) + "."
                + VK_VERSION_MINOR(deviceApiVersion) + "."
                + VK_VERSION_PATCH(deviceApiVersion);
        System.out.println("[Facet] FACET_DRIVER_INFO " + driverLine);
    }

    /** {@return the {@code VkDriverId} as its name}, or the number when it is not one this build knows. */
    private static String driverIdName(int id) {
        switch (id) {
            case KHRDriverProperties.VK_DRIVER_ID_AMD_PROPRIETARY_KHR: return "AMD_PROPRIETARY";
            case KHRDriverProperties.VK_DRIVER_ID_AMD_OPEN_SOURCE_KHR: return "AMD_OPEN_SOURCE";
            case KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR: return "MESA_RADV";
            case KHRDriverProperties.VK_DRIVER_ID_NVIDIA_PROPRIETARY_KHR: return "NVIDIA_PROPRIETARY";
            case KHRDriverProperties.VK_DRIVER_ID_INTEL_PROPRIETARY_WINDOWS_KHR: return "INTEL_PROPRIETARY_WINDOWS";
            case KHRDriverProperties.VK_DRIVER_ID_INTEL_OPEN_SOURCE_MESA_KHR: return "INTEL_OPEN_SOURCE_MESA";
            // Not declared by this LWJGL build (they arrived in later headers), so the spec's numbers are used:
            // VK_DRIVER_ID_MESA_LLVMPIPE = 13, MESA_DOZEN = 18, MESA_NVK = 19.
            case 13: return "MESA_LLVMPIPE";
            case 18: return "MESA_DOZEN";
            case 19: return "MESA_NVK";
            default: return "unknown";
        }
    }

    /**
     * {@return {@code driverVersion} decoded the way its vendor encodes it} - the whole point of naming the ID first.
     * <p>
     * The raw number is meaningless without it: Mesa's drivers (RADV, ANV, llvmpipe) report their own version as
     * {@code VK_MAKE_VERSION(major, minor, patch)}, while NVIDIA packs {@code (major << 22) | (minor << 14) |
     * (subminor << 6) | patch} and AMD's proprietary driver packs its own layout. Anything else is reported raw with
     * "encoding not decoded" rather than guessed at.
     */
    private static String decodeDriverVersion(int id, long version) {
        if (id < 0) {
            return "unavailable";
        }
        if (id == KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR
                || id == KHRDriverProperties.VK_DRIVER_ID_INTEL_OPEN_SOURCE_MESA_KHR
                || id == KHRDriverProperties.VK_DRIVER_ID_AMD_OPEN_SOURCE_KHR
                || id == 13 || id == 18 || id == 19) {
            return VK_VERSION_MAJOR((int) version) + "." + VK_VERSION_MINOR((int) version) + "."
                    + VK_VERSION_PATCH((int) version) + " (mesa vk-version layout)";
        }
        if (id == KHRDriverProperties.VK_DRIVER_ID_NVIDIA_PROPRIETARY_KHR) {
            return ((version >> 22) & 0x3FFL) + "." + ((version >> 14) & 0xFFL) + "."
                    + ((version >> 6) & 0xFFL) + "." + (version & 0x3FL) + " (nvidia layout)";
        }
        return version + " (encoding not decoded for this driverID)";
    }

}
