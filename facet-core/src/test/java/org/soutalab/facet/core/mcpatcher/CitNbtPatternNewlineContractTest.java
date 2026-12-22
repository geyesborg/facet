package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code pattern:}/{@code ipattern:} globs: {@code *}
 * and {@code ?} stand for any characters, including the newline a lore
 * or name string can carry. Translating them to regex {@code .*} /
 * {@code .} without DOTALL left every multi-line value unmatchable.
 */
class CitNbtPatternNewlineContractTest {

    private static boolean matches(Object value, String condition) {
        return CitMatcher.nbtConditionMatches(Map.of("n", value), "n", condition);
    }

    @Test
    void globWildcardsMatchAcrossNewlines() {
        assertTrue(matches("line one\nline two", "pattern:*"));
        assertTrue(matches("line one\nline two", "pattern:line*two"));
        assertTrue(matches("a\nb", "pattern:a?b"));
        assertTrue(matches("Line\nTwo", "ipattern:line*two"));
        assertTrue(matches("a\rb", "pattern:a?b"));
    }

    @Test
    void globMatchingIsOtherwiseUnchanged() {
        assertTrue(matches("Excalibur", "pattern:*Excal*"));
        assertFalse(matches("Excalibur", "pattern:*Durandal*"));
        assertFalse(matches("a\nb", "pattern:a?c"));
        assertFalse(matches("ab", "pattern:a?b?"));
        // regex: keeps its own semantics; the author writes (?s) for dotall.
        assertFalse(matches("a\nb", "regex:a.b"));
        assertTrue(matches("a\nb", "regex:(?s)a.b"));
    }
}
