package org.soutalab.facet.core.cem;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract tests for CEM JSON unicode escapes: the four digits after
 * {@code \\u} are ASCII hex digits. A Unicode decimal or fullwidth
 * digit/letter there is a garbled hex digit and refuses the parse,
 * like any other invalid hex digit; canonical escapes, other escapes
 * and raw Unicode string content are unchanged.
 */
class CemJsonUnicodeEscapeHexContractTest {

    private static String parseString(String json) {
        return ((CemJson.Str) CemJson.parse(json)).value();
    }

    @Test
    void unicodeDigitHexEscapeRefuses() {
        // Arabic-Indic digit one and fullwidth digit one in the escape.
        assertThrows(CemParseException.class,
                () -> CemJson.parse("\"\\u00\u06611\""));
        assertThrows(CemParseException.class,
                () -> CemJson.parse("\"\\u00\uff111\""));
        // Fullwidth letter A as a hex digit.
        assertThrows(CemParseException.class,
                () -> CemJson.parse("\"\\u00\uff211\""));
    }

    @Test
    void asciiHexEscapesUnchanged() {
        assertEquals("A", parseString("\"\\u0041\""));
        assertEquals("J", parseString("\"\\u004a\""));
        assertEquals("J", parseString("\"\\u004A\""));
        assertEquals("\u00e9", parseString("\"\\u00e9\""));
    }

    @Test
    void otherEscapesAndRawUnicodeUnchanged() {
        assertEquals("a\nb\"c\\d", parseString("\"a\\nb\\\"c\\\\d\""));
        assertEquals("cow\u0662\uff12", parseString("\"cow\u0662\uff12\""));
        assertThrows(CemParseException.class,
                () -> CemJson.parse("\"\\u00g1\""));
    }
}
