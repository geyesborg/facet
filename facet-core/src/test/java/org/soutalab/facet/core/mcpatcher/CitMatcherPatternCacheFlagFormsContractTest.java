package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The compiled-pattern cache behind {@code regex:}/{@code iregex:} and
 * the glob forms keys one map per flag combination by the pattern text
 * itself, instead of building a {@code flags + "\0" + regex} key string
 * on every evaluation. The same pattern text under different flag forms
 * must keep each form's own compiled pattern: plain stays case-sensitive
 * and dot-excludes-newline, the i-forms fold case, and the glob forms
 * keep DOTALL. Interleaved repeats run through the cache, not just the
 * first compile.
 */
class CitMatcherPatternCacheFlagFormsContractTest {

    private static boolean matches(Object value, String condition) {
        return CitMatcher.nbtConditionMatches(Map.of("n", value), "n", condition);
    }

    @Test
    void samePatternTextKeepsItsOwnFlagForm() {
        for (int round = 0; round < 3; round++) {
            assertTrue(matches("AbC", "regex:AbC"));
            assertFalse(matches("abc", "regex:AbC"));
            assertTrue(matches("abc", "iregex:AbC"));
            assertTrue(matches("AbC", "iregex:AbC"));
            // Glob forms carry DOTALL; the plain regex form does not.
            assertTrue(matches("a\nc", "pattern:a?c"));
            assertFalse(matches("a\nc", "pattern:A?C"));
            assertTrue(matches("a\nc", "ipattern:A?C"));
            assertFalse(matches("a\nc", "regex:a.c"));
            assertTrue(matches("abc", "regex:a.c"));
        }
    }

    @Test
    void invalidRegexStillRefusesEveryTime() {
        // A pattern that fails to compile is not cached, so the refusal
        // is produced again on the next evaluation, in both forms.
        assertFalse(matches("x", "regex:["));
        assertFalse(matches("x", "regex:["));
        assertFalse(matches("x", "iregex:["));
        assertFalse(matches("x", "iregex:["));
    }
}
