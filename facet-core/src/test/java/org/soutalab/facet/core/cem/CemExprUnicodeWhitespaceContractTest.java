package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The expression tokenizer skipped {@code Character.isWhitespace}, which accepts Unicode
 * spaces and separator controls, so an expression separated by an em space or ideographic
 * space landed even though identifiers and numbers are ASCII-only and {@link CemJson}
 * whitespace is space, tab, CR and LF only. Only that ASCII whitespace is skipped now;
 * a Unicode space refuses like any other unexpected character.
 */
class CemExprUnicodeWhitespaceContractTest {

    @Test
    void unicodeWhitespaceIsRefused() {
        for (String expr : new String[] {
                "1\u2003+2", "1\u3000+2", "1\u2028+2", "1\u000b+2", "1\u001c+2"}) {
            assertThrows(CemParseException.class, () -> CemExprTokenizer.tokenize(expr));
        }
    }

    @Test
    void asciiWhitespaceStillSeparatesTokens() {
        assertEquals(4, CemExprTokenizer.tokenize("1 + 2").size());
        assertEquals(4, CemExprTokenizer.tokenize("1\t+\r\n2").size());
        assertEquals(4, CemExprTokenizer.tokenize("x.y + 1").size());
    }

    @Test
    void noBreakSpaceStillRefuses() {
        assertThrows(CemParseException.class, () -> CemExprTokenizer.tokenize("1\u00a0+2"));
    }
}
