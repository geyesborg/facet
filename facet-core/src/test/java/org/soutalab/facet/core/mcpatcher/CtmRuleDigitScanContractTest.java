package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The {@code weights=} token check and the {@code heights=} end check
 * scan digits in place instead of through {@code chars()} streams
 * (and, for a negative height end, a substring copy). The rulings are
 * the stream form's: ASCII digits only, an explicit 0 weight stays
 * valid, {@code +5} / {@code -0} / a Unicode digit refuse, and a
 * signed-zero height end refuses while {@code -64} parses.
 */
class CtmRuleDigitScanContractTest {

    private static String weights(String value) {
        return CtmRule.weightsRefusal(McPatcherProperties.parse("weights=" + value + "\n"));
    }

    @Test
    void plainDigitWeightsPass() {
        assertNull(weights("0 1 007 2147483647"));
        assertNull(CtmRule.weightsRefusal(McPatcherProperties.parse("method=fixed\n")),
                "absent weights= refuses nothing");
    }

    @Test
    void garbledWeightsRefuseWithTheSameMessages() {
        assertEquals("weights= has no weight", weights(""));
        assertEquals("weights= has a weight '+5' that is not a non-negative whole number",
                weights("+5"));
        assertEquals("weights= has a weight '-0' that is not a non-negative whole number",
                weights("-0"));
        assertEquals("weights= has a negative weight '-5'", weights("1 -5"));
        assertEquals("weights= has a weight '2147483648' that is not a non-negative whole number",
                weights("2147483648"));
        // Arabic-Indic five: parseInt would accept it, the ASCII scan must not.
        assertEquals("weights= has a weight '٥' that is not a non-negative whole number",
                weights("٥"));
        assertEquals("weights= has a weight '1a' that is not a non-negative whole number",
                weights("1a"));
    }

    @Test
    void heightEndsKeepTheStreamRulings() {
        assertTrue(CtmRule.parseHeights(List.of("0", "007", "-64", "(-64)-(-1)"))
                .get(2).contains(-64));
        assertNull(CtmRule.parseHeights(List.of("-0")));
        assertNull(CtmRule.parseHeights(List.of("-00")));
        assertNull(CtmRule.parseHeights(List.of("+64")));
        assertNull(CtmRule.parseHeights(List.of("٦٤")));
        assertNull(CtmRule.parseHeights(List.of("-")));
        assertNull(CtmRule.parseHeights(List.of("64-")));
        assertFalse(CtmRule.parseHeights(List.of("-64--1")).get(0).contains(0));
    }

    @Test
    void digitPredicateMatchesTheStreamOracle() {
        // The stream form is the oracle for which spellings are digits;
        // weightsRefusal must agree on every generated token.
        String[] tokens = {"", "0", "00", "9", "10", "+0", "-0", "1.0",
                "٠١٢", "１２", "a", "1a1", "2147483647", "2147483648"};
        for (String token : tokens) {
            boolean streamDigits = !token.isEmpty()
                    && token.chars().allMatch(c -> c >= '0' && c <= '9');
            boolean parses = false;
            if (streamDigits) {
                try {
                    Integer.parseInt(token);
                    parses = true;
                } catch (NumberFormatException e) {
                    parses = false;
                }
            }
            assertEquals(parses, weights(token) == null, "token '" + token + "'");
        }
    }
}
