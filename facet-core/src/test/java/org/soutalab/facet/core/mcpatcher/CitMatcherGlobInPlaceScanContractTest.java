package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code pattern:}/{@code ipattern:} globs are scanned in place
 * instead of being copied with {@code toCharArray} on every evaluation.
 * The regex built from the glob must stay exactly as it was: {@code *}
 * and {@code ?} are wildcards (newline included, DOTALL), every other
 * character is a quoted literal, and the i-form folds case.
 */
class CitMatcherGlobInPlaceScanContractTest {

    @Test
    void wildcardsAndLiteralsKeepTheirMeaning() {
        assertTrue(CitMatcher.globMatches("*Excal*", "Excalibur"));
        assertTrue(CitMatcher.globMatches("a?c", "abc"));
        assertTrue(CitMatcher.globMatches("a?c", "a\nc"));
        assertTrue(CitMatcher.globMatches("*", "line one\nline two"));
        assertFalse(CitMatcher.globMatches("a?c", "ac"));
        assertFalse(CitMatcher.globMatches("a?c", "abbc"));
        assertFalse(CitMatcher.globMatches("*Durandal*", "Excalibur"));
    }

    @Test
    void regexMetacharactersStayQuotedLiterals() {
        assertTrue(CitMatcher.globMatches("a.c", "a.c"));
        assertFalse(CitMatcher.globMatches("a.c", "abc"));
        assertTrue(CitMatcher.globMatches("a+b[c](d)|e^f$g\\h", "a+b[c](d)|e^f$g\\h"));
        assertFalse(CitMatcher.globMatches("a+b", "aab"));
        assertTrue(CitMatcher.globMatches("", ""));
        assertFalse(CitMatcher.globMatches("", "x"));
        assertTrue(CitMatcher.globMatches("**??", "ab"));
        assertFalse(CitMatcher.globMatches("**??", "a"));
    }

    @Test
    void caseFormsThroughNbtConditionsAreUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "AbC"), "n", "pattern:A?C"));
        assertFalse(CitMatcher.nbtConditionMatches(Map.of("n", "abc"), "n", "pattern:A?C"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "abc"), "n", "ipattern:A?C"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", 123), "n", "raw:pattern:1?3"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", 123), "n", "raw:pattern:1?4"));
    }
}
