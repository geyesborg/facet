package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code SkyLayer}'s three whitespace split sites (numeric blend pair,
 * token lists, axis triple at limit 0) split on one constant text, but
 * each call went through {@code String.split}, which recompiles that
 * pattern for every value in every layer on pack load; they now share
 * one {@code static final Pattern} through {@code splitWhitespace},
 * limit-0 trailing-empty drop included. The {@code hh:mm[:ss]} time
 * spellings scan their colon bounds in place instead of trim-copying
 * the value, regex-splitting it into field substrings and trim-copying
 * each field; their rulings are unchanged, including the trailing
 * colon that makes {@code 12:30:} invalid.
 */
class SkyLayerSplitPatternContractTest {

    @Test
    void sharedPatternIsTheConstantText() {
        assertEquals("\\s+", SkyLayer.WHITESPACE_SPLIT_PATTERN.pattern());
    }

    @Test
    void splitWhitespaceRulingsUnchanged() {
        assertArrayEquals(new String[]{"770", "771"}, SkyLayer.splitWhitespace("770 771"));
        assertArrayEquals(new String[]{"0", "0", "1"}, SkyLayer.splitWhitespace("0  0\t1"));
        // Limit 0, as String.split("\\s+") had: trailing empties dropped,
        // leading and inner runs still yield the empty head field the
        // callers' asciiTrim normally removes first.
        assertArrayEquals(new String[]{"a", "b"}, SkyLayer.splitWhitespace("a b "));
        assertArrayEquals(new String[]{"", "a"}, SkyLayer.splitWhitespace(" a"));
        assertArrayEquals(new String[]{""}, SkyLayer.splitWhitespace(""));
        assertArrayEquals(new String[0], SkyLayer.splitWhitespace(" "));
        // \s is the ASCII set only: a non-breaking space is content.
        assertArrayEquals(new String[]{"a\u00A0b"}, SkyLayer.splitWhitespace("a\u00A0b"));
    }

    @Test
    void timeAndBlendParsesAsBefore() {
        assertEquals(0, SkyLayer.parseG5TimeTicks("6:00"));
        assertEquals(6500, SkyLayer.parseG5TimeTicks("12:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:30:"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:"));
        assertEquals(45045, SkyLayer.parseMcpatcherTimeSeconds("12:30:45"));
        assertEquals(0, SkyLayer.parseMcpatcherTimeSeconds("0:00"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:"));
        // Bounds-scan rulings match the old trim/split/trim chain:
        // ASCII padding around the value and around each field is
        // read through, inner padding and signed/Unicode-digit fields
        // are not, and an overflowing digit run stays invalid.
        assertEquals(6500, SkyLayer.parseG5TimeTicks(" 12 : 30 "));
        assertEquals(45045, SkyLayer.parseMcpatcherTimeSeconds("\t12:30:45\n"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("1 2:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("+12:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:+30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("-0:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("\uFF11\uFF12:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("9999999999:30"));
        assertEquals(-1, SkyLayer.parseG5TimeTicks("12:30:45"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12:30:45:00"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds("12::30"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds(":30"));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds(""));
        assertEquals(-1, SkyLayer.parseMcpatcherTimeSeconds(null));
        List<String> warnings = new ArrayList<>();
        assertEquals(new SkyLayer.Blend(SkyLayer.BlendMode.CUSTOM, 770, 771),
                SkyLayer.Blend.parse("770  771", SkyLayer.Profile.MCPATCHER, warnings));
        assertEquals(List.of(), warnings);
    }
}
