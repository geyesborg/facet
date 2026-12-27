package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code pattern:}/{@code ipattern:} globs are scanned in place
 * instead of being copied with {@code toCharArray} on every evaluation,
 * and the pattern built from a rule's condition string is memoised by
 * that string's identity, so a repeat evaluation does not rebuild the
 * regex text just to probe the compile cache. The regex built from the
 * glob must stay exactly as it was: {@code *} and {@code ?} are
 * wildcards (newline included, DOTALL), every other character is a
 * quoted literal, and the i-form folds case.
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
    void sameInstanceRepeatsAndAlternatingRulesKeepTheirAnswer() {
        String first = new String("pattern:diamond_*");
        String second = new String("pattern:netherite_*");
        String insensitive = new String("ipattern:DIAMOND_*");
        for (int round = 0; round < 3; round++) {
            assertTrue(CitMatcher.nbtConditionMatches(
                    Map.of("n", "diamond_sword"), "n", first));
            assertFalse(CitMatcher.nbtConditionMatches(
                    Map.of("n", "netherite_sword"), "n", first));
            assertTrue(CitMatcher.nbtConditionMatches(
                    Map.of("n", "netherite_sword"), "n", second));
            assertFalse(CitMatcher.nbtConditionMatches(
                    Map.of("n", "diamond_sword"), "n", second));
            // The i-form keeps its own entry: it folds case where the
            // plain form of the same body text does not.
            assertTrue(CitMatcher.nbtConditionMatches(
                    Map.of("n", "diamond_sword"), "n", insensitive));
            assertFalse(CitMatcher.nbtConditionMatches(
                    Map.of("n", "DIAMOND_sword"), "n", first));
        }
        // A negated form carries a different body offset on its own
        // instance and must not reuse the plain entry.
        String negated = new String("!pattern:diamond_*");
        for (int round = 0; round < 3; round++) {
            assertFalse(CitMatcher.nbtConditionMatches(
                    Map.of("n", "diamond_sword"), "n", negated));
            assertTrue(CitMatcher.nbtConditionMatches(
                    Map.of("n", "netherite_sword"), "n", negated));
            assertTrue(CitMatcher.nbtConditionMatches(
                    Map.of("n", "diamond_sword"), "n", first));
        }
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
