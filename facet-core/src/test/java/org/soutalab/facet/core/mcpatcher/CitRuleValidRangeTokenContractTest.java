package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The validity-only range check ({@code validRangeToken}, used by the
 * damage=/stackSize= token lists and the enchantmentIDs=/
 * enchantmentLevels= refusal checks) answers the same question
 * {@code strictRange(token) == null} answered, without building the
 * {@code int[2]} those callers threw away and without the
 * {@code NumberFormatException} a garbled token paid to be refused.
 * The oracle is the pre-change grammar, the same one
 * {@link CitRuleStrictRangeScanContractTest} pins {@code strictRange}
 * to: signed zero, a leading {@code +}, overflow at either int end,
 * ASCII padding around the separator, and Unicode digits all rule
 * identically. {@code trimmedEndsWithDash} likewise replaces an
 * {@code asciiTrim(token).endsWith("-")} copy.
 */
class CitRuleValidRangeTokenContractTest {

    private static boolean production(String token) throws Exception {
        Method m = CitRule.class.getDeclaredMethod("validRangeToken", String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, token);
    }

    private static boolean productionDash(String token) throws Exception {
        Method m = CitRule.class.getDeclaredMethod("trimmedEndsWithDash", String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, token);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
                || c == 0x0B || c == '\f';
    }

    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static void oracleEnd(String s) {
        String t = asciiTrim(s);
        int start = t.startsWith("-") ? 1 : 0;
        if (start == t.length()) {
            throw new NumberFormatException(s);
        }
        boolean nonZero = false;
        for (int i = start; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException(s);
            }
            nonZero |= c != '0';
        }
        if (start == 1 && !nonZero) {
            throw new NumberFormatException(s);
        }
        Integer.parseInt(t);
    }

    private static boolean oracle(String s) {
        String t = asciiTrim(s);
        try {
            if (t.endsWith("-")) {
                oracleEnd(t.substring(0, t.length() - 1));
                return true;
            }
            int dash = t.indexOf('-', 1);
            if (dash > 0) {
                oracleEnd(t.substring(0, dash));
                oracleEnd(t.substring(dash + 1));
                return true;
            }
            oracleEnd(t);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static void check(String token) throws Exception {
        assertEquals(oracle(token), production(token), token);
        assertEquals(asciiTrim(token).endsWith("-"), productionDash(token), token);
    }

    @Test
    void pinnedTokensMatchThePreChangeOracle() throws Exception {
        String[] tokens = {
            "0", "5", "007", "-5", "-007", "5-7", "7-5", "-5--3",
            "-5-3", "5--3", "10-", "-10-", "0-", " 5 ", "\t5-7\r\n",
            "5 - 3", "5- 3", "5 -3", "2147483647", "-2147483648",
            "2147483647-", "-2147483648-2147483647", "0002147483647",
            "5--2147483648", "-2147483648-", "0-0", "-1--1", "  -5 - -3  ",
            // Refusals: signed zero, plus signs, overflow, garble.
            "-0", "-00", "-0-", "0--0", "+5", "5-+3", "+5-7",
            "2147483648", "-2147483649", "99999999999999999999",
            "0002147483648", "", " ", "-", "--", "5--", "- 5",
            "5 -", "5-3-2", "5.0", "5%", "abc", "5a", "a5", "1_0",
            "\u0665", "5-\u0667", "\uFF15", "\u00A05", "5\u00A0", "\u00015", "5\u0001",
            "5 - -", "--5", "5---3",
        };
        for (String token : tokens) {
            check(token);
        }
    }

    @Test
    void randomizedTokensMatchThePreChangeOracle() throws Exception {
        String alphabet = "+-0123456789 \t.x%";
        Random random = new Random(20261228L);
        for (int n = 0; n < 800; n++) {
            int length = random.nextInt(10);
            StringBuilder token = new StringBuilder(length);
            for (int i = 0; i < length; i++) {
                token.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            check(token.toString());
        }
        // Long digit runs around the int boundary.
        for (int n = 0; n < 200; n++) {
            StringBuilder token = new StringBuilder();
            if (random.nextBoolean()) {
                token.append('-');
            }
            int digits = 8 + random.nextInt(5);
            for (int i = 0; i < digits; i++) {
                token.append((char) ('0' + random.nextInt(10)));
            }
            if (random.nextBoolean()) {
                token.append('-');
                int tail = 1 + random.nextInt(4);
                for (int i = 0; i < tail; i++) {
                    token.append((char) ('0' + random.nextInt(10)));
                }
            }
            check(token.toString());
        }
    }
}
