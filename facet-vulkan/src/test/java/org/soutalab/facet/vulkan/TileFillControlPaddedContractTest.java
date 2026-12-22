package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Control-padded tile-fill colours: probe whitespace is ASCII, so a control pad keeps its pad
 * and refuses like an em-space pad, instead of arming the instrument as the canonical colour.
 */
class TileFillControlPaddedContractTest {

    @Test
    void aControlPaddedColourRefuses() {
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\u001cFFFF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF0000\u001d"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\u0001FF000000"));
    }

    @Test
    void anAsciiPaddedColourStillLandsAsCanonical() {
        assertEquals(0xFFFF0000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(" \tFFFF0000\r\n"));
        assertEquals(0xFF000000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\u000bff000000\f"));
    }

    @Test
    void canonicalAndMalformedColoursAreUnchanged() {
        assertEquals(0xFFFF0000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(null));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(""));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\u2003FFFF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF0000\u00a0"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("ZZZZ0000"));
    }
}
