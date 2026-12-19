package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} numeric conditions compare against each tag's own
 * type. {@code ForgeCitItemView} preserves Float/Long tag types when it
 * flattens NBT, so the matcher must not widen them through double:
 * 0.1f widened stringifies as 0.10000000149011612 and a long above
 * 2^53 loses digits, making exact pack values unmatchable. Every case
 * runs the production matcher and judges by what it returns.
 */
class CitNbtNumericStringFormContractTest {

    private static boolean matches(Object value, String expected) {
        return CitMatcher.nbtConditionMatches(Map.of("v", value), "v", expected);
    }

    @Test
    void floatTagsMatchTheirFloatFormNotTheWidenedDouble() {
        assertTrue(matches(0.1f, "0.1"));
        assertFalse(matches(0.1f, "0.10000000149011612"));
        assertTrue(matches(1.5f, "1.5"));
        assertTrue(matches(-0.25f, "-0.25"));
    }

    @Test
    void longTagsMatchExactlyAboveDoublePrecision() {
        assertTrue(matches(1234567890123456789L, "1234567890123456789"));
        assertFalse(matches(1234567890123456789L, "1.2345678901234568E18"));
        assertTrue(matches(Long.MAX_VALUE, "9223372036854775807"));
        assertTrue(matches(-1234567890123456789L, "-1234567890123456789"));
        assertTrue(matches(1000000000000000L, "1000000000000000"));
    }

    @Test
    void integralTagsKeepTheNoDecimalPointForm() {
        assertTrue(matches(1, "1"));
        assertFalse(matches(1, "1.0"));
        assertTrue(matches((byte) 1, "1"));
        assertTrue(matches((short) -2, "-2"));
        assertTrue(matches(0L, "0"));
    }

    @Test
    void floatAndDoubleTagsKeepTheirDecimalPoint() {
        assertTrue(matches(3.0f, "3.0"));
        assertFalse(matches(3.0f, "3"));
        assertTrue(matches(3.0d, "3.0"));
        assertFalse(matches(3.0d, "3"));
        assertTrue(matches(0.1d, "0.1"));
    }

    @Test
    void patternRegexAndNegationSeeTheTypePreservingForm() {
        assertTrue(matches(0.1f, "pattern:0.*"));
        assertTrue(matches(1234567890123456789L, "regex:^[0-9]{19}$"));
        assertTrue(matches(0.1f, "!0.2"));
        assertFalse(matches(0.1f, "!0.1"));
    }
}
