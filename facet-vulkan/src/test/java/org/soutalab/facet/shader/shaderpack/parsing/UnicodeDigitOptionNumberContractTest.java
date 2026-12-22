package org.soutalab.facet.shader.shaderpack.parsing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * GLSL and option numbers write ASCII digits, but {@code takeNumber}
 * scanned {@code Character.isDigit}, so fullwidth and Arabic-Indic
 * digits were taken as a number token no shader line can write.
 * Canonical plain, fractional, exponent and f-suffixed forms are
 * unchanged.
 */
class UnicodeDigitOptionNumberContractTest {

    @Test
    void unicodeDigitNumbersAreNotTaken() {
        assertNull(new ParsedString("\uFF11\uFF12").takeNumber());
        assertNull(new ParsedString("\u0661\u0662").takeNumber());
        assertNull(new ParsedString("-\uFF11").takeNumber());
        assertNull(new ParsedString("1.\uFF15").takeNumber());
    }

    @Test
    void unicodeDigitSuffixEndsTheNumber() {
        assertEquals("1", new ParsedString("1\uFF12").takeNumber());
        assertEquals("1", new ParsedString("1e\uFF13").takeNumber());
        assertEquals("1.5", new ParsedString("1.5e-\uFF12").takeNumber());
    }

    @Test
    void canonicalNumbersAreUnchanged() {
        assertEquals("12", new ParsedString("12").takeNumber());
        assertEquals("-3", new ParsedString("-3").takeNumber());
        assertEquals("0.5f", new ParsedString("0.5f").takeNumber());
        assertEquals("1e3", new ParsedString("1e3").takeNumber());
        assertEquals("1.5e-2", new ParsedString("1.5e-2").takeNumber());
        assertEquals("2E+1", new ParsedString("2E+1").takeNumber());
    }

    @Test
    void wordSuffixStillEndsAtTheMantissa() {
        assertEquals("1", new ParsedString("1else").takeNumber());
    }
}
