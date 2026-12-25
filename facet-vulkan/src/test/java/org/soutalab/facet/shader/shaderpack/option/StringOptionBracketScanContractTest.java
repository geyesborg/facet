package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The allowed-values bracket is scanned in place instead of substring +
 * regex split + stream. The scan must keep the old reading exactly:
 * maximal non-whitespace runs, where whitespace is the ASCII set
 * {@code \s} uses (space/tab/CR/LF/VT/FF) and nothing else — a Unicode
 * space or a control stays inside its value.
 */
class StringOptionBracketScanContractTest {

    private static List<String> allowed(String comment, String defaultValue) {
        return StringOption.create(OptionType.DEFINE, "QUALITY", comment, defaultValue)
                .getAllowedValues();
    }

    @Test
    void everyAsciiWhitespaceSeparates() {
        assertEquals(List.of("0", "1", "2", "3", "4", "5", "6"),
                allowed("[0\t1\n2\r3\u000B4\f5 6]", "0"));
        assertEquals(List.of("LOW", "HIGH"),
                allowed("Quality [\t LOW\r\n\tHIGH \f]", "LOW"),
                "leading, trailing and repeated separators yield no empties");
    }

    @Test
    void emptyAndAllWhitespaceBracketsDeclareNoValues() {
        assertEquals(List.of("1"), allowed("[]", "1"));
        assertEquals(List.of("1"), allowed("[\t\n\r\u000B\f ]", "1"),
                "an all-whitespace bracket leaves only the default");
    }

    @Test
    void unicodeSpaceAndControlStayInsideTheValue() {
        assertEquals(List.of("LOW\u2003HIGH", "MED"),
                allowed("[LOW\u2003HIGH MED]", "MED"),
                "an em space is not ASCII whitespace, so it does not separate");
        assertEquals(List.of("LOW\u00A0HIGH", "MED"),
                allowed("[LOW\u00A0HIGH MED]", "MED"),
                "a no-break space does not separate either");
        assertEquals(List.of("A\u001CB", "C"),
                allowed("[A\u001CB C]", "C"),
                "a control at or below space is not a separator");
    }

    @Test
    void sliderTokensSurviveTheScan() {
        StringOption slider = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[\t0  10\n1 ]", "5");
        assertTrue(slider.sliderRange().isPresent());
        assertEquals(0.0, slider.sliderRange().get().min());
        assertEquals(10.0, slider.sliderRange().get().max());
        assertEquals(1.0, slider.sliderRange().get().step());
    }
}
