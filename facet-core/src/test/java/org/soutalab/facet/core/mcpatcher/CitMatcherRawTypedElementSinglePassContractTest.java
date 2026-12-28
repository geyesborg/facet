package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Method;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * A {@code raw:} typed-array element accumulates its magnitude in
 * the digit-validation scan instead of copying the digits out and
 * letting a parse call rescan them (throwing on overflow), and an
 * already-canonical element returns itself. The pre-change form is
 * the oracle: sign, leading zeros (including long zero runs),
 * signed zero, suffix case, a missing suffix, every kind's bounds
 * and overflow all rule exactly as they did, and non-ASCII digits
 * still refuse.
 */
class CitMatcherRawTypedElementSinglePassContractTest {

    private static String production(String token, char kind) throws Exception {
        Method m = CitMatcher.class.getDeclaredMethod(
                "parseRawTypedElement", String.class, char.class);
        m.setAccessible(true);
        return (String) m.invoke(null, token, kind);
    }

    private static String oracle(String token, char kind) {
        int length = token.length();
        int i = 0;
        if (i < length && (token.charAt(i) == '+' || token.charAt(i) == '-')) {
            i++;
        }
        int digitStart = i;
        while (i < length && token.charAt(i) >= '0' && token.charAt(i) <= '9') {
            i++;
        }
        if (i == digitStart) {
            return null;
        }
        int digitEnd = i;
        if (i < length) {
            char suffix = token.charAt(i);
            if (i + 1 != length
                    || (suffix != 'b' && suffix != 'B'
                            && suffix != 'l' && suffix != 'L')) {
                return null;
            }
            char upper = suffix == 'b' ? 'B' : suffix == 'l' ? 'L' : suffix;
            if (upper != kind) {
                return null;
            }
        }
        String digits = digitEnd == length ? token : token.substring(0, digitEnd);
        try {
            return switch (kind) {
                case 'B' -> Byte.parseByte(digits) + "b";
                case 'I' -> Integer.parseInt(digits) + "";
                default -> Long.parseLong(digits) + "L";
            };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Test
    void pinnedElementsMatchTheParseOracle() throws Exception {
        String[] tokens = {
            "0", "-0", "+0", "007", "-007", "000", "64b", "64B", "64",
            "-12b", "127b", "128b", "-128B", "-129b", "127", "128",
            "2147483647", "2147483648", "-2147483648", "-2147483649",
            "9223372036854775807L", "9223372036854775808L",
            "-9223372036854775808l", "-9223372036854775809L",
            "0009223372036854775807L", "00000000000000000000001L",
            "99999999999999999999L", "18446744073709551615L",
            "1b", "1B", "1l", "1L", "1", "-1", "+1b", "-0b", "0L", "-0L",
            "1x", "1bb", "b", "", "+", "-", "1.5", "1e2", "++1", "+-1",
            "١٢٣", "1٢b", "１", " 1b", "1b ", "+127b",
        };
        for (String token : tokens) {
            for (char kind : new char[] {'B', 'I', 'L'}) {
                assertEquals(oracle(token, kind), production(token, kind),
                        token + " kind " + kind);
            }
        }
    }

    @Test
    void canonicalElementsReturnThemselves() throws Exception {
        String byteElement = "64b";
        String intElement = "-987654";
        String longElement = "1234567890123L";
        assertSame(byteElement, production(byteElement, 'B'));
        assertSame(intElement, production(intElement, 'I'));
        assertSame(longElement, production(longElement, 'L'));
    }

    @Test
    void randomizedElementsMatchTheParseOracle() throws Exception {
        String alphabet = "+-0123456789bBlLx.";
        Random random = new Random(20261228L);
        for (int n = 0; n < 4000; n++) {
            int length = random.nextInt(24);
            StringBuilder token = new StringBuilder(length);
            for (int j = 0; j < length; j++) {
                token.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String text = token.toString();
            char kind = "BIL".charAt(random.nextInt(3));
            assertEquals(oracle(text, kind), production(text, kind),
                    text + " kind " + kind);
        }
    }
}
