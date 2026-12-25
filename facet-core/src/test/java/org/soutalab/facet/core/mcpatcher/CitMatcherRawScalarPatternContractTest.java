package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The raw-scalar grammar is one shared compiled pattern and the
 * one-char type suffix dispatches on its ASCII-folded char instead
 * of a lower-cased copy. Every suffix in either case must keep
 * landing on its exact typed form, decimal bodies must keep
 * refusing integral suffixes, overflow and non-finite literals
 * must keep refusing, and bodies the grammar does not claim must
 * keep falling through to the unquoted-token form. Every case
 * runs the production matcher.
 */
class CitMatcherRawScalarPatternContractTest {

    private static boolean matches(Object value, String rawBody) {
        return CitMatcher.nbtConditionMatches(Map.of("n", value), "n", "raw:" + rawBody);
    }

    @Test
    void everySuffixInEitherCaseLandsOnItsTypedForm() {
        assertTrue(matches((byte) 64, "64b"));
        assertTrue(matches((byte) 64, "64B"));
        assertTrue(matches((short) 64, "64s"));
        assertTrue(matches((short) 64, "64S"));
        assertTrue(matches(64L, "64l"));
        assertTrue(matches(64L, "64L"));
        assertTrue(matches(64.0f, "64f"));
        assertTrue(matches(64.0f, "64F"));
        assertTrue(matches(64.0d, "64d"));
        assertTrue(matches(64.0d, "64D"));
        assertTrue(matches(64, "64"), "no suffix stays the int form");
        assertFalse(matches(64, "64B"), "an int tag is not a byte");
        assertFalse(matches((byte) 64, "64"), "a byte tag is not the int form");
        assertFalse(matches(64.0d, "64F"), "a double tag is not a float");
        assertFalse(matches(64.0f, "64D"), "a float tag is not a double");
    }

    @Test
    void signsDecimalsAndExponentsKeepTheirForms() {
        assertTrue(matches((byte) 1, "+1B"), "a leading + normalises away");
        assertTrue(matches((short) -2, "-2S"));
        assertTrue(matches(1.5f, "1.5f"));
        assertTrue(matches(1.5d, "1.5"));
        assertTrue(matches(100.0d, "1e2"));
        assertTrue(matches(100.0f, "1E2F"));
        assertTrue(matches(0.5d, ".5d"));
        assertTrue(matches(5.0d, "5."));
        assertFalse(matches(1.5d, "1.5f"));
    }

    @Test
    void decimalBodiesRefuseIntegralSuffixes() {
        assertFalse(matches((byte) 1, "1.5b"));
        assertFalse(matches((short) 1, "1.5S"));
        assertFalse(matches(1L, "1e2L"), "an exponent body is decimal");
        assertFalse(matches((byte) 1, "1.0B"));
    }

    @Test
    void overflowAndNonFiniteLiteralsRefuse() {
        assertFalse(matches((byte) -128, "128b"));
        assertFalse(matches((short) -32768, "32768s"));
        assertFalse(matches(-2147483648, "2147483648"));
        assertFalse(matches(2147483648L, "2147483648"), "past int range needs the L");
        assertTrue(matches(2147483648L, "2147483648L"));
        assertFalse(matches(Float.POSITIVE_INFINITY, "1e999f"));
        assertFalse(matches(Double.POSITIVE_INFINITY, "1e999d"));
        assertFalse(matches(Double.POSITIVE_INFINITY, "1e999"));
    }

    @Test
    void bodiesOutsideTheGrammarStayUnquotedTokens() {
        assertTrue(matches("64x", "64x"), "x is not a type suffix");
        assertFalse(matches(64, "64x"));
        assertFalse(matches("64\u212A", "64\u212A"),
                "the Kelvin sign is not a suffix letter and not a token char");
        assertFalse(matches(64, "64\u212A"));
        assertTrue(matches("truex", "truex"));
        assertTrue(matches((byte) 1, "true"), "true stays the byte form");
        assertTrue(matches((byte) 0, "false"));
    }

    @Test
    void compoundBodiesParseEveryScalarElement() {
        Map<String, Object> tag = Map.of("a", (byte) 1, "b", (short) 2, "c", 3.5f);
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("tag", tag), "tag", "raw:{a:1B,b:2S,c:3.5F}"));
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("tag", tag), "tag", "raw:{a:1B,b:2S,c:3.5D}"));
    }
}
