package org.soutalab.facet.shader.stareval.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * TokenRules identifiers and numbers are ASCII-only, but
 * {@code skipWhitespace} used {@code Character.isWhitespace}, so an
 * expression separated by a Unicode space landed. Canonical ASCII
 * spacing (including VT/FF) is unchanged.
 */
class StarevalUnicodeWhitespaceContractTest {

    private static char firstAfter(String input) {
        return new StringReader(input).peek();
    }

    @Test
    void unicodeSpacesAreNotSkipped() {
        assertEquals('\u2003', firstAfter("\u2003a"));
        assertEquals('\u3000', firstAfter("\u3000a"));
        assertEquals('\u2028', firstAfter("\u2028a"));
    }

    @Test
    void unicodeAndControlSeparatorsAreNotSkipped() {
        assertEquals('\u1680', firstAfter("\u1680a"));
        assertEquals('\u001C', firstAfter("\u001Ca"));
        assertEquals('\u00A0', firstAfter("\u00A0a"));
    }

    @Test
    void canonicalAsciiWhitespaceIsUnchanged() {
        assertEquals('a', firstAfter(" a"));
        assertEquals('a', firstAfter("\t\r\na"));
        assertEquals('a', firstAfter("\u000B\fa"));
        StringReader reader = new StringReader("a b");
        assertEquals('a', reader.read());
        reader.skipWhitespace();
        assertEquals('b', reader.peek());
    }
}
