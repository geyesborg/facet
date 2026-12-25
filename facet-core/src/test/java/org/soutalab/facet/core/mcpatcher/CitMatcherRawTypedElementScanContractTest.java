package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code raw:} typed-array elements scanned in place instead of
 * compiling {@code ([+-]?\d+)([bBlL])?} per element: sign, leading
 * zeros and suffix case normalise exactly as the pattern form did,
 * the suffix set stays b/B/l/L only, non-ASCII digits refuse, and
 * out-of-range values refuse instead of widening. Every case runs
 * the production matcher.
 */
class CitMatcherRawTypedElementScanContractTest {

    @Test
    void signsLeadingZerosAndSuffixCaseNormalise() {
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, -2, 0}), "n", "raw:[B;+01B,-02b,-0]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{127, -128}), "n", "raw:[b;127,-128]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{7, -7}), "n", "raw:[I;+007,-7]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new long[]{7L, -7L}), "n", "raw:[L;+007l,-7L]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1, -2}), "n", "raw:[B; 1b , -2 ]"),
                "space around an element still trims");
    }

    @Test
    void suffixSetStaysByteAndLongOnly() {
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{1}), "n", "raw:[I;1I]"),
                "i/I is not an int suffix");
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{1}), "n", "raw:[I;1i]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1}), "n", "raw:[B;1l]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new long[]{1L}), "n", "raw:[L;1B]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1}), "n", "raw:[B;1bb]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1}), "n", "raw:[B;b1]"));
    }

    @Test
    void nonAsciiDigitsAndMalformedElementsRefuse() {
        // Arabic-Indic and fullwidth digits are not \d here.
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{1}), "n", "raw:[B;١b]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{1}), "n", "raw:[I;１]"));
        for (String form : new String[] {"raw:[B;+]", "raw:[B;-]", "raw:[B;+b]",
                "raw:[B;1.0]", "raw:[B;.1]", "raw:[B;1e2]", "raw:[B;++1]",
                "raw:[B;+-1]", "raw:[B;1-]", "raw:[B;  ]"}) {
            assertFalse(CitMatcher.nbtConditionMatches(
                    Map.of("n", new byte[]{1}), "n", form), form);
        }
    }

    @Test
    void rangeRefusalsUnchanged() {
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{127}), "n", "raw:[B;128]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new byte[]{-128}), "n", "raw:[B;-129b]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{Integer.MAX_VALUE}), "n",
                "raw:[I;2147483647]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new int[]{Integer.MAX_VALUE}), "n",
                "raw:[I;2147483648]"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("n", new long[]{Long.MAX_VALUE}), "n",
                "raw:[L;9223372036854775807L]"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("n", new long[]{Long.MAX_VALUE}), "n",
                "raw:[L;9223372036854775808L]"));
    }
}
