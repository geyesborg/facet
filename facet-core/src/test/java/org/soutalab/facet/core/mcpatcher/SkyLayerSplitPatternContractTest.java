package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code SkyLayer}'s three whitespace field sites (numeric blend pair,
 * token lists, axis triple) used to ASCII-trim-copy every value and run
 * the shared whitespace regex split over that copy, per value in every
 * layer on pack load; they now scan the field bounds in place through
 * {@code whitespaceFields}, cutting each field out of the original
 * value once. The ASCII whitespace set is exactly the regex whitespace
 * set, so the fields are the old trim-then-split fields. The
 * {@code hh:mm[:ss]} time spellings scan their colon bounds in place
 * the same way; their rulings are unchanged, including the trailing
 * colon that makes {@code 12:30:} invalid.
 */
class SkyLayerSplitPatternContractTest {

    @Test
    void whitespaceFieldsRulingsUnchanged() {
        assertArrayEquals(new String[]{"770", "771"}, SkyLayer.whitespaceFields("770 771"));
        assertArrayEquals(new String[]{"0", "0", "1"}, SkyLayer.whitespaceFields("0  0\t1"));
        // Padding is read through in place, as the old asciiTrim did:
        // no empty head or tail field, and a blank value (which every
        // caller rules out first) yields no fields.
        assertArrayEquals(new String[]{"a", "b"}, SkyLayer.whitespaceFields(" a b "));
        assertArrayEquals(new String[]{"a"}, SkyLayer.whitespaceFields("\t a \n"));
        assertArrayEquals(new String[0], SkyLayer.whitespaceFields(""));
        assertArrayEquals(new String[0], SkyLayer.whitespaceFields(" "));
        // Every regex-whitespace member separates, VT and FF included.
        assertArrayEquals(new String[]{"a", "b", "c", "d", "e", "f"},
                SkyLayer.whitespaceFields("a b\tc\rd\ne\u000Bf"));
        assertArrayEquals(new String[]{"a", "b"}, SkyLayer.whitespaceFields("a\fb"));
        // The set is ASCII only: a non-breaking space and the
        // FS-GS-RS-US controls are content, not separators.
        assertArrayEquals(new String[]{"a\u00A0b"}, SkyLayer.whitespaceFields("a\u00A0b"));
        assertArrayEquals(new String[]{"a\u001Cb"}, SkyLayer.whitespaceFields("a\u001Cb"));
        // The bounds form reads only inside the caller's trimmed
        // bounds, which is how the blend pair scans its value.
        assertArrayEquals(new String[]{"770", "771"},
                SkyLayer.whitespaceFields(" 770 771 ", 1, 8));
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
        // Padded numeric pair and unknown-name warning read as before.
        assertEquals(new SkyLayer.Blend(SkyLayer.BlendMode.CUSTOM, 770, 771),
                SkyLayer.Blend.parse(" 770\t771 ", SkyLayer.Profile.MCPATCHER, warnings));
        assertEquals(SkyLayer.Blend.of(SkyLayer.BlendMode.ADD),
                SkyLayer.Blend.parse(" bogus ", SkyLayer.Profile.OPTIFINE_G5, warnings));
        assertEquals(List.of("unknown blend 'bogus'; falling back to add"), warnings);
    }
}
