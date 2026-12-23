package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A slider bracket is {@code [min max step]} in plain decimal. The
 * slider-token guard refused control/Unicode padding, but then used
 * bare {@code Double.parseDouble}, which also accepts the Java-only
 * hex float ({@code 0x1p3} = 8) and {@code f}/{@code F}/{@code d}/
 * {@code D} suffixes ({@code 1.0f}) as canonical, so a bracket no
 * pack writes as a slider range read as one (and skipped the
 * allowed-value dedupe a plain value list gets) instead of staying
 * a value list like other garbled tokens.
 */
class StringOptionSliderBracketSpellingContractTest {

    private static StringOption option(String bracket, String defaultValue) {
        return StringOption.create(OptionType.CONST, "AMOUNT", bracket, defaultValue);
    }

    @Test
    void javaSpellingsAreAValueListNotASlider() {
        assertTrue(option("[0x0p0 0x1p3 0x1p0]", "0").sliderRange().isEmpty(),
                "hex-float tokens are not a slider range");
        assertTrue(option("[0.0f 2.0f 0.5f]", "0.0").sliderRange().isEmpty(),
                "f-suffixed tokens are not a slider range");
        assertTrue(option("[0.0D 2.0 0.5]", "0.0").sliderRange().isEmpty(),
                "one d-suffixed token spoils the bracket");
        assertTrue(option("[0 1e1f 1]", "0").sliderRange().isEmpty(),
                "an exponent with an f suffix is not a slider token");
        assertEquals(List.of("1.0f", "2.0", "0"),
                option("[1.0f 1.0f 2.0]", "0").getAllowedValues(),
                "a non-slider bracket dedupes like any value list");
    }

    @Test
    void plainDecimalBracketsAreUnchanged() {
        StringOption.SliderRange range = option("[0.0 2.0 0.25]", "0.5")
                .sliderRange().orElseThrow();
        assertEquals(0.0, range.min());
        assertEquals(2.0, range.max());
        assertEquals(0.25, range.step());
        assertEquals(10.0, option("[0 1e1 2.5]", "0").sliderRange().orElseThrow().max(),
                "exponent tokens still read");
        assertEquals(0.5, option("[.5 5. 0.5]", "1").sliderRange().orElseThrow().min(),
                "leading-dot and trailing-dot fractions still read");
        assertEquals(-1.0, option("[-1 +2.5 0.5]", "0").sliderRange().orElseThrow().min(),
                "signed tokens still read");
        assertTrue(option("[LOW MEDIUM HIGH]", "LOW").sliderRange().isEmpty(),
                "word tokens stay a value list");
    }
}
