package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 146 under #1822: {@code tokens} trimmed the value twice
 * and then ran {@code split("\\s+")}, compiling the regex (and a
 * matcher and the token array) on every call. The token runs are
 * now scanned in place after one trim, so which tokens a value
 * yields is unchanged: ASCII whitespace runs separate, a trailing
 * run yields no empty token, and Unicode spaces and controls stay
 * inside a token.
 */
class McPatcherPropertiesTokensScanContractTest {

    private static List<String> tokens(String value) {
        return McPatcherProperties.parse("key=" + value + "\n").tokens("key");
    }

    @Test
    void absentAndBlankValuesYieldNoTokens() {
        assertEquals(List.of(),
                McPatcherProperties.parse("other=1\n").tokens("key"));
        assertEquals(List.of(), tokens(""));
        assertEquals(List.of(), tokens("   "));
        assertEquals(List.of(), tokens("\t \u000B\f"));
    }

    @Test
    void asciiWhitespaceRunsSeparateTokens() {
        assertEquals(List.of("one"), tokens("one"));
        assertEquals(List.of("one", "two", "three"),
                tokens("  one   two\tthree  "));
        assertEquals(List.of("a", "b", "c", "d"),
                tokens("a\tb\u000Bc\fd"));
        // A repeated key reads its last value, as before.
        assertEquals(List.of("last", "wins"), McPatcherProperties
                .parse("key=first value\nkey=last wins\n").tokens("key"));
    }

    @Test
    void unicodeSpacesAndControlsStayInsideTokens() {
        // \s is ASCII-only, so an em space or a control is token text,
        // not a separator, and does not trim away at the edges either.
        assertEquals(List.of("a\u2003b", "c"), tokens("a\u2003b c"));
        assertEquals(List.of("\u001Ca", "b\u001D"),
                tokens("\u001Ca b\u001D"));
        assertEquals(List.of("a\u00A0b"), tokens("a\u00A0b"));
    }

    @Test
    void escapedSpacesStillSeparateAndYieldNoTrailingToken() {
        // The stored value is unescaped, so an escaped space is plain
        // whitespace by the time tokens reads it: it separates in the
        // middle and trims at the end, with no empty token after it.
        assertEquals(List.of("a", "b"), tokens("a\\ b"));
        assertEquals(List.of("a"), tokens("a\\ "));
        assertEquals(List.of("a\\b"), tokens("a\\\\b"));
    }

    @Test
    void tokenListRefusesWrites() {
        List<String> tokens = tokens("one two");
        assertThrows(UnsupportedOperationException.class,
                () -> tokens.add("three"));
        assertThrows(UnsupportedOperationException.class,
                () -> tokens.set(0, "three"));
        assertThrows(UnsupportedOperationException.class,
                () -> tokens.remove(0));
    }
}
