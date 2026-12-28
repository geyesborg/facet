package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code parseMaterialId} runs for every {@code block.}/{@code item.}/
 * {@code entity.} key at pack load. It validated the ASCII digits in
 * one scan, then {@code Integer.parseInt} rescanned the same digits
 * (throwing on overflow into the malformed catch). The scan now
 * accumulates the value as it validates; the rulings are unchanged:
 * signed zero and any non-ASCII-digit spelling drop as garbled, plain
 * zero, {@code +100} and leading zeros parse, both int bounds land,
 * and overflow drops.
 */
class IdMapMaterialIdSinglePassContractTest {

    private static Integer parse(String key, int offset) throws Exception {
        Method method = IdMap.class.getDeclaredMethod(
                "parseMaterialId", String.class, int.class);
        method.setAccessible(true);
        return (Integer) method.invoke(null, key, offset);
    }

    /** The pre-change implementation, as oracle. */
    private static Integer oracle(String text, int offset) {
        int start = offset < text.length()
                && (text.charAt(offset) == '+' || text.charAt(offset) == '-')
                ? offset + 1 : offset;
        if (start == text.length()) {
            return null;
        }
        boolean allZero = true;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
            if (c != '0') {
                allZero = false;
            }
        }
        if (allZero && text.charAt(offset) == '-') {
            return null;
        }
        try {
            return Integer.parseInt(text, offset, text.length(), 10);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Test
    void fixedSpellingsBehindEveryPrefixKeepTheirRulings() throws Exception {
        String[] prefixes = {"block.", "item.", "entity.", "BLOCK.", ""};
        String[] cases = {
                "", "+", "-", "0", "00", "+0", "-0", "-00", "1", "0100",
                "+100", "-1", "-01", "2147483647", "2147483648",
                "-2147483648", "-2147483649", "21474836470",
                "0002147483647", "0002147483648", "-0002147483648",
                "-0002147483649", "000000000000000000000100",
                "99999999999999999999", "9999999999x", "-9999999999x",
                "1a", "a1", "1a2", " 1", "1 ", "++1", "--1", "+-1", "-+1",
                "١٠٠", "-٠", "１００", "1_000", "0x10",
        };
        for (String prefix : prefixes) {
            for (String text : cases) {
                String key = prefix + text;
                assertEquals(oracle(key, prefix.length()),
                        parse(key, prefix.length()), "key: '" + key + "'");
            }
        }
    }

    @Test
    void randomizedSpellingsBehindAPrefixMatchTheOracle() throws Exception {
        String alphabet = "+-0123456789aZ ._\u0660\u0661\uff10";
        Random random = new Random(0x531L);
        for (int trial = 0; trial < 4000; trial++) {
            int length = random.nextInt(16);
            StringBuilder key = new StringBuilder("block.");
            for (int i = 0; i < length; i++) {
                key.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String spelling = key.toString();
            assertEquals(oracle(spelling, "block.".length()),
                    parse(spelling, "block.".length()),
                    "key: '" + spelling + "'");
        }
        for (int trial = 0; trial < 2000; trial++) {
            long value = (long) random.nextInt() + random.nextInt(3) - 1;
            String key = "entity." + value;
            assertEquals(oracle(key, "entity.".length()),
                    parse(key, "entity.".length()), "key: '" + key + "'");
        }
    }

    @Test
    void boundsLandAndOverflowDrops() throws Exception {
        assertEquals(Integer.MAX_VALUE, parse("block.2147483647", 6));
        assertEquals(Integer.MIN_VALUE, parse("block.-2147483648", 6));
        assertEquals(null, parse("block.2147483648", 6));
        assertEquals(null, parse("block.-2147483649", 6));
        assertEquals(100, parse("block.000000000000000000000100", 6));
        assertEquals(null, parse("block.-0", 6));
        assertEquals(0, parse("block.+0", 6));
    }
}
