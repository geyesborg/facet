package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code parsePlainInt} runs for every CTM integer key
 * ({@code minHeight}/{@code maxHeight}/{@code weight}/
 * {@code randomLoops}, plus the legacy-bound, randomLoops and
 * garbled-key checks re-reading them) at pack load. It validated
 * the ASCII digits in one scan, then {@code Integer.parseInt}
 * rescanned the same digits. The scan now accumulates the value
 * as it validates; the rulings are unchanged: ASCII pads stripped,
 * control/Unicode pads refuse, {@code +5} and signed zero refuse
 * with the whole value, a non-digit anywhere refuses the same way
 * even after overflowing digits, plain forms and both int bounds
 * land, and an all-digit overflow refuses with parseInt's own
 * error message.
 */
class CtmRulePlainIntSinglePassContractTest {

    private static String parse(String v) throws Exception {
        Method method = CtmRule.class.getDeclaredMethod("parsePlainInt", String.class);
        method.setAccessible(true);
        try {
            return "ok:" + method.invoke(null, v);
        } catch (InvocationTargetException e) {
            return "nfe:" + e.getCause().getMessage();
        }
    }

    /** The pre-change implementation, as oracle. */
    private static String oracle(String v) {
        int start = 0;
        while (start < v.length() && isAsciiWhitespace(v.charAt(start))) {
            start++;
        }
        int end = v.length();
        while (end > start && isAsciiWhitespace(v.charAt(end - 1))) {
            end--;
        }
        int digitsFrom = start < end && v.charAt(start) == '-' ? start + 1 : start;
        if (digitsFrom == end) {
            return "nfe:" + v;
        }
        boolean nonZero = false;
        for (int i = digitsFrom; i < end; i++) {
            char c = v.charAt(i);
            if (c < '0' || c > '9') {
                return "nfe:" + v;
            }
            nonZero |= c != '0';
        }
        if (digitsFrom > start && !nonZero) {
            return "nfe:" + v;
        }
        try {
            return "ok:" + Integer.parseInt(v, start, end, 10);
        } catch (NumberFormatException e) {
            return "nfe:" + e.getMessage();
        }
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    @Test
    void fixedSpellingsKeepTheirRulings() throws Exception {
        String[] pads = {"", " ", "\t", "\u000B", "\f", " \t ", "\u001c", "\u2003", "\u00A0"};
        String[] cores = {
                "", "-", "+", "0", "00", "+0", "-0", "-00", "5", "007", "-5", "-007",
                "+5", "2147483647", "-2147483648", "2147483648", "-2147483649",
                "9999999999", "99999999999999999999", "0002147483648", "21474836470",
                "4294967296", "5a", "a5", "1.5", "0x10", "--1", "+-1", "1-1",
                "2147483648a", "99999999999999999999a", "-0a",
                "00000000000000000005", "-00000000002147483648",
                "-00000000002147483649", "٥", "１２３", "1_000",
        };
        for (String left : pads) {
            for (String core : cores) {
                for (String right : pads) {
                    String v = left + core + right;
                    assertEquals(oracle(v), parse(v), "value: '" + v + "'");
                }
            }
        }
    }

    @Test
    void randomizedSpellingsMatchTheOracle() throws Exception {
        String alphabet = "+-0123456789aAfFxX. \t٥１\u2003\u001ceE_";
        Random random = new Random(0x532L);
        for (int trial = 0; trial < 4000; trial++) {
            StringBuilder v = new StringBuilder();
            if (random.nextInt(4) == 0) {
                v.append('-');
            }
            int length = random.nextInt(16);
            for (int i = 0; i < length; i++) {
                v.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String spelling = v.toString();
            assertEquals(oracle(spelling), parse(spelling), "value: '" + spelling + "'");
        }
        for (int trial = 0; trial < 2000; trial++) {
            StringBuilder v = new StringBuilder();
            if (random.nextBoolean()) {
                v.append('-');
            }
            int length = 1 + random.nextInt(13);
            for (int i = 0; i < length; i++) {
                v.append((char) ('0' + random.nextInt(10)));
            }
            String spelling = v.toString();
            assertEquals(oracle(spelling), parse(spelling), "value: '" + spelling + "'");
        }
    }

    @Test
    void boundsLandAndSignedZeroRefuses() throws Exception {
        assertEquals("ok:" + Integer.MAX_VALUE, parse("2147483647"));
        assertEquals("ok:" + Integer.MIN_VALUE, parse("-2147483648"));
        assertEquals("ok:0", parse("000"));
        assertEquals("nfe:-0", parse("-0"));
        assertEquals("nfe:+5", parse("+5"));
        assertEquals("nfe:Error at index 9 in: \"2147483648\"", parse("2147483648"));
        assertEquals("nfe:Error at index 10 in: \"-2147483649\"", parse("-2147483649"));
    }
}
