package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code facet.debug.mirrorSourceLogLimit} resolves through the tree's
 * numeric-knob grammar: surrounding ASCII whitespace is ignored, so a
 * padded {@code " 64 "} is the bound asked for instead of
 * {@code Integer.getInteger} silently resolving it to the default 16 and
 * capping the MIRROR_SOURCE census early. Drives the pure production parse.
 */
class VulkanTextureRegistryMirrorSourceLogLimitContractTest {

    @Test
    void asciiPaddedPropertyIsTheBoundAskedFor() {
        assertEquals(64, VulkanTextureRegistry.mirrorSourceLogLimit(" 64 "));
        assertEquals(64, VulkanTextureRegistry.mirrorSourceLogLimit("\t64\r\n"));
        assertEquals(1, VulkanTextureRegistry.mirrorSourceLogLimit(" 1"));
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("16"));
        assertEquals(64, VulkanTextureRegistry.mirrorSourceLogLimit("0x40"));
        assertEquals(8, VulkanTextureRegistry.mirrorSourceLogLimit("010"));
        assertEquals(64, VulkanTextureRegistry.mirrorSourceLogLimit("+64"));
    }

    @Test
    void unsetUnrecognisedAndBelowOneKeepTheDefault() {
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit(null));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("garbage"));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit(""));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("0"));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("-4"));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("\u200364"));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("64\u001c"));
        assertEquals(16, VulkanTextureRegistry.mirrorSourceLogLimit("9999999999"));
    }
}
