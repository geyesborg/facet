package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Token whitespace is ASCII: a control-padded {@code WxH} size is invalid
 * like an em-space pad already is, instead of landing as canonical
 * because {@code String.trim} removed the pad.
 */
class FontGlyphProbeSizeControlPaddedContractTest {

    @Test
    void controlPaddedSizesRefuse() {
        assertNull(FontGlyphProbe.parseSize("\u001c1920x1080"));
        assertNull(FontGlyphProbe.parseSize("1920x1080\u001d"));
        assertNull(FontGlyphProbe.parseSize("\u00011920x\u00011080\u0001"));
        assertNull(FontGlyphProbe.parseSize(" \u001c1920x1080 "));
    }

    @Test
    void unicodePaddedSizesStillRefuse() {
        assertNull(FontGlyphProbe.parseSize("\u20031920x1080"));
        assertNull(FontGlyphProbe.parseSize("1920x1080\u2003"));
    }

    @Test
    void canonicalAsciiPaddedAndInvalidAreUnchanged() {
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize("1920x1080"));
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize(" 1920x1080 "));
        assertArrayEquals(new int[]{800, 600},
                FontGlyphProbe.parseSize("\t\n\u000b800x600\u000c\r"));
        assertNull(FontGlyphProbe.parseSize("0x1080"));
        assertNull(FontGlyphProbe.parseSize("1920x0"));
        assertNull(FontGlyphProbe.parseSize("-1920x1080"));
        assertNull(FontGlyphProbe.parseSize("1920"));
        assertNull(FontGlyphProbe.parseSize("x1080"));
        assertNull(FontGlyphProbe.parseSize("1920x"));
        assertNull(FontGlyphProbe.parseSize(""));
        assertNull(FontGlyphProbe.parseSize(null));
    }
}
