package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A {@code regex:}/{@code iregex:} evaluation no longer copies the
 * pattern body out with {@code substring} just to build the
 * compile-cache key when the same condition string instance was the
 * last one compiled under those flags: the refusal check and the
 * matcher in one evaluation, and the same rule on the next frame,
 * reuse that entry. Identity plus body offset pins the exact pattern
 * text, so repeats, interleaved rules, negated forms, the
 * {@code raw:} combinations, and invalid patterns must all answer
 * exactly as the substring path did.
 */
class CitMatcherRegexIdentityMemoContractTest {

    private static boolean matches(Object value, String condition) {
        return CitMatcher.nbtConditionMatches(Map.of("n", value), "n", condition);
    }

    @Test
    void sameInstanceRepeatsKeepTheirAnswer() {
        String condition = new String("regex:Ab+");
        for (int round = 0; round < 3; round++) {
            assertTrue(matches("Abbb", condition));
            assertFalse(matches("abbb", condition));
            assertFalse(matches("Ab", condition.replace("Ab+", "Ab{2}")));
        }
    }

    @Test
    void interleavedRulesDoNotShareAnEntry() {
        String first = new String("regex:a+");
        String second = new String("regex:b+");
        String insensitive = new String("iregex:A+");
        for (int round = 0; round < 3; round++) {
            assertTrue(matches("aaa", first));
            assertFalse(matches("aaa", second));
            assertTrue(matches("bbb", second));
            assertFalse(matches("bbb", first));
            // The i-form compiles under its own flags, never the plain
            // entry the same body text left behind.
            assertTrue(matches("AAA", insensitive));
            assertFalse(matches("AAA", first));
        }
    }

    @Test
    void negatedAndRawFormsKeepTheirOffset() {
        String negated = new String("!regex:a+");
        String raw = new String("raw:regex:6.");
        String rawInsensitive = new String("raw:iregex:64S");
        for (int round = 0; round < 3; round++) {
            assertFalse(matches("aaa", negated));
            assertTrue(matches("bbb", negated));
            assertTrue(matches(64, raw));
            assertFalse(matches(7, raw));
            assertTrue(matches((short) 64, rawInsensitive));
            assertFalse(matches((short) 64, new String("raw:regex:64S")));
        }
    }

    @Test
    void invalidRegexStillRefusesEveryTime() {
        // Only a successful compile is memoised, so the refusal is
        // produced again on the next evaluation, in both forms.
        String invalid = new String("regex:[");
        String invalidInsensitive = new String("iregex:[");
        assertFalse(matches("x", invalid));
        assertFalse(matches("x", invalid));
        assertFalse(matches("x", invalidInsensitive));
        assertFalse(matches("x", invalidInsensitive));
        // And a valid rule after the invalid ones still compiles.
        assertTrue(matches("aaa", new String("regex:a+")));
    }
}
