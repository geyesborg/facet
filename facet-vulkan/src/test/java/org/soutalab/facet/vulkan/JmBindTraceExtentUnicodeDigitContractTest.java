package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/**
 * A Unicode-digit {@code facet.jm.tileDumpExtent} value selects the
 * 512x512 default, like a control-padded extent already did, instead of
 * {@code Integer.parseInt} accepting the digits through
 * {@code Character.digit} and selecting the canonical extent.
 */
class JmBindTraceExtentUnicodeDigitContractTest {

    @Test
    void unicodeDigitExtentsSelectTheDefault() {
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\uFF12\uFF15\uFF16x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "256x\uFF11\uFF12\uFF18"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\uFF12\uFF15\uFF16x\uFF11\uFF12\uFF18"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\u0662\u0665\u0666x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "256x\u0967\u0968\u096E"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "25\uFF16x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "+\uFF12\uFF15\uFF16x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        " \uFF12\uFF15\uFF16x128 "));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\uFF10256x128"));
    }

    @Test
    void canonicalAndAsciiPaddedExtentsAreUnchanged() {
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("256x128"));
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(" 256x128 "));
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\t\n\u000B256x128\f\r"));
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("+256x+128"));
        assertArrayEquals(new int[] {256, 128},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("0256x0128"));
    }

    @Test
    void controlPaddedAndMalformedExtentsStillSelectTheDefault() {
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\u001C256x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "\u2003256x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(null));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(""));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("0x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("-256x128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent("256X128"));
        assertArrayEquals(new int[] {512, 512},
                VulkanImmediateTextureRecordsPipeline.parseJmBindTraceExtent(
                        "9999999999x128"));
    }
}
