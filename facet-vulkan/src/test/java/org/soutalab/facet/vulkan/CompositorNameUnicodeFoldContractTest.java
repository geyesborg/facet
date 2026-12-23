package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s or dotless-i spelling of an SDL
 * compositor name misses instead of folding onto the WINDOWS/WIN32/ANDROID
 * surface branch because {@code equalsIgnoreCase} folded U+017F to
 * {@code s} and U+0131 to {@code i}. Drives the pure seat the compositor
 * branch reads go through.
 */
class CompositorNameUnicodeFoldContractTest {

    @Test
    void unicodeSpellingsMiss() {
        assertFalse(VulkanSwapchain.asciiEqualsIgnoreCase("WINDOWS", "WINDOW\u017f"));
        assertFalse(VulkanSwapchain.asciiEqualsIgnoreCase("WIN32", "W\u0131N32"));
        assertFalse(VulkanSwapchain.asciiEqualsIgnoreCase("ANDROID", "ANDRO\u0131D"));
    }

    @Test
    void canonicalAsciiAnyCaseNamesAreUnchanged() {
        assertTrue(VulkanSwapchain.asciiEqualsIgnoreCase("WINDOWS", "windows"));
        assertTrue(VulkanSwapchain.asciiEqualsIgnoreCase("WIN32", "Win32"));
        assertTrue(VulkanSwapchain.asciiEqualsIgnoreCase("X11", "x11"));
        assertTrue(VulkanSwapchain.asciiEqualsIgnoreCase("COCOA", "cocoa"));
        assertTrue(VulkanSwapchain.asciiEqualsIgnoreCase("ANDROID", "android"));
        assertFalse(VulkanSwapchain.asciiEqualsIgnoreCase("WINDOWS", "X11"));
        assertFalse(VulkanSwapchain.asciiEqualsIgnoreCase("WINDOWS", null));
    }
}
