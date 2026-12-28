package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code sliderRange()} read each bracket token's decimal scale by
 * building a {@code BigDecimal} and stripping its trailing zeros
 * (#1822 seat 519). The tokens reaching that read already passed the
 * plain-decimal slider-token guard, so the scale is now scanned from
 * the spelling. These pins hold the rulings the {@code BigDecimal}
 * read produced: plain fractions keep their full dot-digit count,
 * exponent spellings scale by fraction digits minus exponent less
 * stripped trailing zeros, a zero mantissa scales to zero, and an
 * exponent too large for {@code BigDecimal} keeps the old dot-digit
 * fallback.
 */
class StringOptionSliderScaleScanContractTest {

    private static StringOption.SliderRange range(String bracket) {
        return StringOption.create(OptionType.CONST, "AMOUNT", bracket, "0")
                .sliderRange().orElseThrow();
    }

    @Test
    void plainFractionsKeepDotDigitCount() {
        StringOption.SliderRange plain = range("[0.0 2.0 0.25]");
        assertEquals(2, plain.decimals());
        assertTrue(plain.decimal());
        assertEquals(2, range("[-1.50 1.50 0.05]").decimals(),
                "trailing zeros in a plain fraction still count");
        assertEquals(0, range("[0 100 1]").decimals());
        assertFalse(range("[0 100 1]").decimal());
        StringOption.SliderRange dotted = range("[0. 2. 1.]");
        assertEquals(0, dotted.decimals());
        assertTrue(dotted.decimal(), "a bare dot still marks the bracket decimal");
    }

    @Test
    void exponentSpellingsScaleArithmetically() {
        assertEquals(2, range("[0 1e1 2.5e-1]").decimals(),
                "2.5e-1 scales to two decimals");
        assertEquals(2, range("[0 1e1 1.50e-1]").decimals(),
                "a stripped trailing zero lowers the exponent scale");
        assertEquals(4, range("[0 1 1.2300e-2]").decimals());
        assertEquals(1, range("[0 1E2 5E-1]").decimals(),
                "5E-1 scales to one decimal");
        assertTrue(range("[0 1e2 5e-1]").decimal(),
                "a positive scale marks the bracket decimal with no dot");
        assertEquals(2, range("[0.00 1.00e2 1.0e1]").decimals(),
                "plain dot digits still win beside exponent tokens");
    }

    @Test
    void zeroMantissaAndOverflowFallbackKeepOldRulings() {
        StringOption.SliderRange zero = range("[0.00e5 2 1]");
        assertEquals(0, zero.decimals(), "a zero mantissa scales to zero");
        assertTrue(zero.decimal(), "its dot still marks the bracket decimal");
        assertEquals(1, range("[1e-2147483648 1 0.1]").decimals(),
                "an exponent BigDecimal refused falls back to the other tokens");
        assertEquals(13, range("[1.5e-2147483648 2 1]").decimals(),
                "the fallback counts dot digits including the exponent text");
    }
}
