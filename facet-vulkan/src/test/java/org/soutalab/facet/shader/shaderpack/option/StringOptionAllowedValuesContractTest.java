package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Spacing inside an option's allowed-values bracket must not change the
 * values: the single-space split turned a leading or doubled space into
 * an empty allowed value the menu could cycle to (blanking the define),
 * and shifted the {@code [min max step]} tokens {@code sliderRange()}
 * reads back.
 */
class StringOptionAllowedValuesContractTest {

    private static List<String> allowed(String comment, String defaultValue) {
        return StringOption.create(OptionType.DEFINE, "QUALITY", comment, defaultValue)
                .getAllowedValues();
    }

    @Test
    void extraSpacesDoNotInsertAnEmptyValue() {
        assertEquals(List.of("0", "1", "2"), allowed("[0 1 2]", "1"));
        assertEquals(List.of("0", "1", "2"), allowed("[0  1 2]", "1"),
                "a doubled space is still one separator");
        assertEquals(List.of("0", "1", "2"), allowed("[ 0 1 2]", "1"),
                "a leading space is not an empty first value");
        assertEquals(List.of("0", "1", "2"), allowed("[0 1 2 ]", "1"));
        assertEquals(List.of("0", "1", "2"), allowed("[0\t1  2]", "1"),
                "tabs separate values the same way spaces do");
        assertEquals(List.of("LOW", "HIGH"), allowed("Quality [ LOW  HIGH ]", "LOW"));
    }

    @Test
    void emptyBracketAndAppendedDefaultStayClean() {
        assertEquals(List.of("1"), allowed("[]", "1"),
                "an empty bracket declares no values, so only the default remains");
        assertEquals(List.of("1"), allowed("[  ]", "1"));
        assertEquals(List.of("0", "2", "1"), allowed("[0  2]", "1"),
                "a default outside the bracket is still appended, with no empty value");
    }

    @Test
    void sliderRangeSurvivesBracketSpacing() {
        StringOption slider = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[0  10 1]", "5");
        assertTrue(slider.sliderRange().isPresent(),
                "a doubled space must not shift the [min max step] tokens");
        assertEquals(0.0, slider.sliderRange().get().min());
        assertEquals(10.0, slider.sliderRange().get().max());
        assertEquals(1.0, slider.sliderRange().get().step());

        StringOption leading = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[ 0.0 1.0 0.1]", "0.5");
        assertTrue(leading.sliderRange().isPresent());
        assertEquals(0.1, leading.sliderRange().get().step());
    }

    @Test
    void duplicateValuesDoNotTrapMenuCycling() {
        assertEquals(List.of("1", "2"), allowed("[1 1 2]", "1"),
                "the menu advances via indexOf(current), so a repeated 1 "
                        + "would cycle 1 -> 1 and 2 would be unreachable");
        assertEquals(List.of("1", "2", "3"), allowed("[1 2 1 3]", "1"),
                "everything after a repeat is unreachable the same way");
        assertEquals(List.of("LOW", "HIGH"), allowed("[LOW HIGH LOW]", "LOW"));
        assertEquals(List.of("1", "2"), allowed("[1 1]", "2"),
                "a default outside the bracket is still appended once");
    }

    @Test
    void sliderBracketInScientificNotationKeepsItsPrecision() {
        StringOption slider = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[0 1e-1 1e-2]", "0");
        assertTrue(slider.sliderRange().isPresent());
        assertEquals(2, slider.sliderRange().get().decimals(),
                "1e-2 steps need two decimal digits even though no token "
                        + "contains a dot");
        assertEquals("0.01", slider.sliderRange().get().nextValue("0"),
                "counting dot digits gave decimals 0, so every step "
                        + "formatted back to \"0\" and the slider stuck");
        assertEquals("0.1", slider.sliderRange().get().nextValue("0.09"));
        assertEquals("0.0", slider.sliderRange().get().nextValue("0.1"),
                "wrapping past the maximum returns to the minimum");

        StringOption integer = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[0 10 1]", "5");
        assertEquals(0, integer.sliderRange().get().decimals());
        assertEquals("6", integer.sliderRange().get().nextValue("5"),
                "a plain integer bracket still formats as integers");

        StringOption decimal = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[0.0 1.0 0.1]", "0.5");
        assertEquals("0.6", decimal.sliderRange().get().nextValue("0.5"),
                "a plain decimal bracket formats exactly as before");
    }

    @Test
    void sliderBracketRepeatingATokenStaysVerbatim() {
        StringOption slider = StringOption.create(
                OptionType.DEFINE, "EXPOSURE", "[1 3 1]", "2");
        assertEquals(List.of("1", "3", "1", "2"), slider.getAllowedValues(),
                "a valid [min max step] bracket can repeat a token; "
                        + "sliderRange() reads the three tokens back");
        assertTrue(slider.sliderRange().isPresent());
        assertEquals(1.0, slider.sliderRange().get().min());
        assertEquals(3.0, slider.sliderRange().get().max());
        assertEquals(1.0, slider.sliderRange().get().step());
    }

    @Test
    void controlPaddedSliderBracketIsNotCanonical() {
        // Double.parseDouble trims controls itself, so a control pad the
        // bracket's ASCII split left on a token landed as the canonical
        // slider range; an em-space pad already refused.
        assertFalse(StringOption.create(OptionType.DEFINE, "EXPOSURE",
                "[\u001C0 10 1]", "5").sliderRange().isPresent());
        assertFalse(StringOption.create(OptionType.DEFINE, "EXPOSURE",
                "[0 10\u001D 1]", "5").sliderRange().isPresent());
        assertFalse(StringOption.create(OptionType.DEFINE, "EXPOSURE",
                "[0 10 \u00011]", "5").sliderRange().isPresent());
        assertFalse(StringOption.create(OptionType.DEFINE, "EXPOSURE",
                "[0 10 1\u001F]", "5").sliderRange().isPresent());
        assertFalse(StringOption.create(OptionType.DEFINE, "EXPOSURE",
                "[\u20030 10 1]", "5").sliderRange().isPresent());
        assertTrue(StringOption.create(OptionType.DEFINE, "EXPOSURE",
                "[ 0\t10  1 ]", "5").sliderRange().isPresent(),
                "ASCII spacing around the bracket is unchanged");
    }
}
