package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unicode-digit tile-fill colours: hex digits are ASCII, so a fullwidth, Arabic-Indic,
 * Devanagari or mixed-digit colour refuses (instrument off) like a control-padded colour,
 * instead of arming the instrument as the canonical colour through
 * {@code Long.parseLong} accepting Unicode digits via {@code Character.digit}.
 */
class TileFillUnicodeDigitContractTest {

    @Test
    void aUnicodeDigitColourRefuses() {
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF\uFF10\uFF10\uFF10\uFF10"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16\uFF17\uFF18"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FF\u0661\u0662\u0663\u0664\u0665\u0666"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FF\u0967\u0968\u0969\u096A\u096B\u096C"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF000\uFF10"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(" FFFF\uFF10\uFF10\uFF10\uFF10 "));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("+\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16\uFF17"));
    }

    @Test
    void canonicalAndMalformedColoursAreUnchanged() {
        assertEquals(0xFFFF0000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF0000"));
        assertEquals(0xFFFF0000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("ffff0000"));
        assertEquals(0xFFFF0000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(" \tFFFF0000\r\n"));
        assertEquals(0x0F000000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("+F000000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(null));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(""));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\u001cFFFF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("\u2003FFFF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FF0000"));
        assertEquals(0L, VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("ZZZZ0000"));
    }
}
