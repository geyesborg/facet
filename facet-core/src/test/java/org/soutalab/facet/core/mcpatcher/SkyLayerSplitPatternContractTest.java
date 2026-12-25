package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code SkyLayer}'s five split sites split on two constant texts —
 * whitespace at limit 0 (numeric blend pair, token lists, axis triple)
 * and {@code :} keeping trailing empties (both {@code hh:mm[:ss]} time
 * spellings) — but each call went through {@code String.split}, which
 * recompiles that pattern for every value in every layer on pack load.
 * All five now share two {@code static final Pattern}s through
 * {@code splitWhitespace} / {@code splitColonKeepTrailing}; the split
 * rulings are unchanged, including the limit-0 trailing-empty drop and
 * the kept trailing empty that makes {@code 12:30:} invalid.
 */
class SkyLayerSplitPatternContractTest {

    @Test
    void sharedPatternsAreTheConstantTexts() {
        assertEquals("\\s+", SkyLayer.WHITESPACE_SPLIT_PATTERN.pattern());
        assertEquals(":", SkyLayer.COLON_SPLIT_PATTERN.pattern());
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
    void splitColonKeepTrailingRulingsUnchanged() {
        assertArrayEquals(new String[]{"12", "30"}, SkyLayer.splitColonKeepTrailing("12:30"));
        assertArrayEquals(new String[]{"12", "30", "45"},
                SkyLayer.splitColonKeepTrailing("12:30:45"));
        // Limit -1, as String.split(":", -1) had: trailing empties kept,
        // so the malformed trailing-colon forms stay field-count wrong.
        assertArrayEquals(new String[]{"12", "30", ""},
                SkyLayer.splitColonKeepTrailing("12:30:"));
        assertArrayEquals(new String[]{"12", ""}, SkyLayer.splitColonKeepTrailing("12:"));
        assertArrayEquals(new String[]{"", "30"}, SkyLayer.splitColonKeepTrailing(":30"));
        assertArrayEquals(new String[]{""}, SkyLayer.splitColonKeepTrailing(""));
        assertArrayEquals(new String[]{"", ""}, SkyLayer.splitColonKeepTrailing(":"));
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
        List<String> warnings = new ArrayList<>();
        assertEquals(new SkyLayer.Blend(SkyLayer.BlendMode.CUSTOM, 770, 771),
                SkyLayer.Blend.parse("770  771", SkyLayer.Profile.MCPATCHER, warnings));
        assertEquals(List.of(), warnings);
    }
}
