package org.soutalab.facet.vulkan;

import java.util.Set;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PresentationInstanceExtensionsTest {
    @Test void win32SurfaceIsRequestedWhenLoaderSupportsIt() {
        assertEquals(List.of("VK_KHR_surface", "VK_KHR_win32_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_win32_surface", "VK_EXT_debug_utils")));
    }

    @Test void linuxSurfaceExtensionsRemainSupportedAndMissingOnesAreNotForced() {
        assertEquals(List.of("VK_KHR_surface", "VK_KHR_xlib_surface", "VK_KHR_wayland_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_xlib_surface", "VK_KHR_wayland_surface")));
        assertEquals(List.of(), VulkanContext.presentationInstanceExtensions(Set.of()));
    }

    @Test void macRequestsMetalSurfaceAndPortabilityEnumerationWhenAdvertised() {
        assertEquals(List.of("VK_KHR_surface", "VK_EXT_metal_surface", "VK_KHR_portability_enumeration"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_EXT_metal_surface", "VK_KHR_portability_enumeration"),
                        true));
    }

    @Test void nonMacNeverRequestsMetalSurfaceOrPortabilityEnumeration() {
        // Even a loader advertising both names gets neither off macOS: the request list there is
        // exactly what it was before macOS had a path.
        assertEquals(List.of("VK_KHR_surface", "VK_KHR_win32_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_win32_surface", "VK_EXT_metal_surface",
                                "VK_KHR_portability_enumeration"),
                        false));
        assertEquals(List.of("VK_KHR_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_EXT_metal_surface",
                                "VK_KHR_portability_enumeration")));
    }

    @Test void macDoesNotForcePortabilityExtensionsTheLoaderDoesNotAdvertise() {
        assertEquals(List.of("VK_KHR_surface"),
                VulkanContext.presentationInstanceExtensions(Set.of("VK_KHR_surface"), true));
    }

    @Test void enumerationFlagIsSetExactlyWhenTheExtensionIsEnabled() {
        // The pair rule: the flag without the extension is refused by current loaders
        // (VK_ERROR_INCOMPATIBLE_DRIVER), and the extension without the flag enumerates no
        // portability devices, so the flag is derived from the enabled list itself.
        assertEquals(
                org.lwjgl.vulkan.KHRPortabilityEnumeration.VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR,
                VulkanContext.instanceCreateFlags(
                        List.of("VK_KHR_surface", "VK_KHR_portability_enumeration")));
        assertEquals(0, VulkanContext.instanceCreateFlags(
                List.of("VK_KHR_surface", "VK_EXT_metal_surface")));
        assertEquals(0, VulkanContext.instanceCreateFlags(List.of()));
    }

    @Test void portabilitySubsetIsEnabledExactlyWhenAdvertised() {
        assertTrue(VulkanContext.portabilitySubsetRequired(Set.of("VK_KHR_portability_subset")));
        assertFalse(VulkanContext.portabilitySubsetRequired(Set.of("VK_KHR_swapchain")));
        assertFalse(VulkanContext.portabilitySubsetRequired(Set.of()));
    }

    @Test void macintoshDetectionUsesTheJvmOsNameVocabulary() {
        assertTrue(VulkanContext.isMacintosh("Mac OS X"));
        assertFalse(VulkanContext.isMacintosh("Linux"));
        assertFalse(VulkanContext.isMacintosh("Windows 11"));
        assertFalse(VulkanContext.isMacintosh(null));
    }

    @Test void androidSurfaceIsRequestedWhenRuntimeIsAndroid() {
        assertEquals(List.of("VK_KHR_surface", "VK_KHR_android_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_android_surface", "VK_EXT_debug_utils"),
                        false, true));
    }

    @Test void nonAndroidNeverRequestsAndroidSurface() {
        // Even a loader advertising the name gets nothing off Android: the request list there is
        // exactly what it was before Android had a path. The older overloads delegate with
        // android=false, so they are pinned here too.
        assertEquals(List.of("VK_KHR_surface", "VK_KHR_win32_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_win32_surface", "VK_KHR_android_surface"),
                        false, false));
        assertEquals(List.of("VK_KHR_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_android_surface"), false));
        assertEquals(List.of("VK_KHR_surface"),
                VulkanContext.presentationInstanceExtensions(
                        Set.of("VK_KHR_surface", "VK_KHR_android_surface")));
    }

    @Test void androidDoesNotForceAnExtensionTheLoaderDoesNotAdvertise() {
        assertEquals(List.of("VK_KHR_surface"),
                VulkanContext.presentationInstanceExtensions(Set.of("VK_KHR_surface"), false, true));
    }

    @Test void androidDetectionUsesTheJavaVendorVocabulary() {
        assertTrue(VulkanContext.isAndroid("The Android Project"));
        assertFalse(VulkanContext.isAndroid("Eclipse Adoptium"));
        assertFalse(VulkanContext.isAndroid(null));
    }

    @Test void androidDetectionUsesTheZygoteEnvironmentVocabulary() {
        // The device-measured launcher family (Amethyst's hosted JVM, 2026-12-03): java.vendor is
        // "N/A" and android.os.Build is invisible to the JVM, but the app process environment
        // carries the zygote variables. Either variable alone is the signal; empty strings are
        // not (a scrubbed-but-present variable must not read as Android).
        assertTrue(VulkanContext.isAndroidEnvironment("/system", "/data"));
        assertTrue(VulkanContext.isAndroidEnvironment("/system", null));
        assertTrue(VulkanContext.isAndroidEnvironment(null, "/data"));
        assertFalse(VulkanContext.isAndroidEnvironment(null, null));
        assertFalse(VulkanContext.isAndroidEnvironment("", ""));
        assertFalse(VulkanContext.isAndroidEnvironment("", null));
    }
}
