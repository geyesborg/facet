package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A slider's current value is spelled in plain decimal. nextValue and
 * prevValue parsed it with bare {@code Double.parseDouble}, which also
 * accepts the Java-only hex float ({@code 0x1p1} = 2), {@code f}/
 * {@code F}/{@code d}/{@code D} suffixes ({@code 1.0f}), the
 * {@code Infinity}/{@code NaN} words and space/control padding as
 * canonical, so a garbled current value stepped from that number
 * instead of being treated as the minimum like other unparseable
 * values.
 */
class StringOptionSliderCurrentValueSpellingContractTest {

    private static StringOption.SliderRange range() {
        return StringOption.create(OptionType.CONST, "AMOUNT", "[0.0 2.0 0.5]", "0.0")
                .sliderRange().orElseThrow();
    }

    @Test
    void javaSpellingsAreTreatedAsTheMinimum() {
        StringOption.SliderRange range = range();
        // Garbled current value = minimum: next steps up one, prev wraps to max.
        for (String garbled : new String[] {
                "0x1p1", "1.0f", "1.0D", "1e0f", "Infinity", "NaN", " 1.0", "1.0 ", "LOW", ""}) {
            assertEquals("0.5", range.nextValue(garbled),
                    "next from garbled '" + garbled + "' steps from the minimum");
            assertEquals("2.0", range.prevValue(garbled),
                    "prev from garbled '" + garbled + "' wraps from the minimum");
        }
        assertEquals("0.5", range.nextValue(null), "null steps from the minimum");
        assertEquals("2.0", range.prevValue(null), "null wraps from the minimum");
    }

    @Test
    void plainDecimalCurrentValuesAreUnchanged() {
        StringOption.SliderRange range = range();
        assertEquals("1.5", range.nextValue("1.0"));
        assertEquals("0.5", range.prevValue("1.0"));
        assertEquals("0.0", range.nextValue("2.0"), "next past the maximum wraps");
        assertEquals("2.0", range.prevValue("0.0"), "prev below the minimum wraps");
        assertEquals("1.5", range.nextValue("1e0"), "exponent spelling still reads");
        assertEquals("1.0", range.nextValue(".5"), "leading-dot fraction still reads");
        assertEquals("1.0", range.nextValue("+0.5"), "signed spelling still reads");
    }
}
