package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A Unicode-digit font-glyph probe size must not seat as canonical:
 * {@code Integer.parseInt} accepts Unicode digits through
 * {@code Character.digit}, so a fullwidth, Arabic-Indic or Devanagari
 * {@code WxH} extent armed the canonical framebuffer/atlas size for the
 * device-pixel and texel-crop math, instead of refusing like a control-
 * or em-space-padded extent. Canonical, ASCII-padded, plus-signed and
 * leading-zero spellings still parse.
 */
class FontGlyphProbeSizeUnicodeDigitContractTest {

    @Test
    void unicodeDigitSizeRefuses() {
        assertNull(FontGlyphProbe.parseSize("\uff11\uff19\uff12\uff10x\uff11\uff10\uff18\uff10"),
                "a fullwidth extent must refuse like a control-padded one");
        assertNull(FontGlyphProbe.parseSize("\u0661\u0669\u0662\u0660x\u0661\u0660\u0668\u0660"),
                "an Arabic-Indic extent must refuse like a control-padded one");
        assertNull(FontGlyphProbe.parseSize("\u0967\u096f\u0968\u0966x\u0967\u0966\u096e\u0966"),
                "a Devanagari extent must refuse like a control-padded one");
        assertNull(FontGlyphProbe.parseSize("192\uff10x1080"),
                "a mixed ASCII/fullwidth width must refuse");
        assertNull(FontGlyphProbe.parseSize("1920x\uff11\uff10\uff18\uff10"),
                "a fullwidth height must refuse");
        assertNull(FontGlyphProbe.parseSize("+\uff11\uff19\uff12\uff10x1080"),
                "a plus sign must not rescue a fullwidth width");
        assertNull(FontGlyphProbe.parseSize(" \uff11\uff19\uff12\uff10 x \uff11\uff10\uff18\uff10 "),
                "ASCII padding must not rescue a fullwidth extent");
    }

    @Test
    void canonicalAndAsciiPaddedSizesStillParse() {
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize("1920x1080"));
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize(" 1920 x 1080 "));
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize("\t1920\r\nx\u000b1080\u000c"));
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize("+1920x+1080"));
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize("01920x01080"));
        assertArrayEquals(new int[]{1, 1}, FontGlyphProbe.parseSize("1x1"));
        assertNull(FontGlyphProbe.parseSize(null));
        assertNull(FontGlyphProbe.parseSize(""));
        assertNull(FontGlyphProbe.parseSize("junk"));
        assertNull(FontGlyphProbe.parseSize("1920"));
        assertNull(FontGlyphProbe.parseSize("0x1080"));
        assertNull(FontGlyphProbe.parseSize("-1920x1080"));
        assertNull(FontGlyphProbe.parseSize("9999999999x1080"));
        assertNull(FontGlyphProbe.parseSize("\u001c1920x1080"),
                "a control-padded extent still refuses");
        assertNull(FontGlyphProbe.parseSize("\u20031920x1080"),
                "an em-space-padded extent still refuses");
    }
}
