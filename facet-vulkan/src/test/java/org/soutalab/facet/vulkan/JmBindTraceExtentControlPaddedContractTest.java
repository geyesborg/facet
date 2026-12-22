package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/**
 * A control-padded {@code facet.jm.tileDumpExtent} value keeps its pad and
 * selects the 512x512 default, like an em-space pad already did, instead of
 * {@code String.trim} stripping the control and selecting the padded extent.
 */
class JmBindTraceExtentControlPaddedContractTest {

    @Test
    void controlPaddedExtentsSelectTheDefault() {
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("\u001c256x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("256x128\u001d"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(" \u0001256x128\u0001 "));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("256x\u001c128"));
    }

    @Test
    void canonicalAndAsciiPaddedExtentsAreUnchanged() {
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("256x128"));
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(" 256x128 "));
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("\t\n\u000b256x128\f\r"));
    }

    @Test
    void unicodePaddedAndMalformedExtentsStillSelectTheDefault() {
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("\u2003256x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(null));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(""));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("0x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("256X128"));
    }
}
