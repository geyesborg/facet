package org.soutalab.celtium.vulkan;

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
}
