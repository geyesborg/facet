package org.soutalab.facet.core.util;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The shared ASCII-whitespace split must keep the pattern split's
 * limit-0 rulings exactly, because every token-list caller was
 * written against them: a leading run yields a leading empty
 * token, trailing empties drop, empty text is one empty token,
 * all-whitespace text is none, and only the ASCII {@code \s} set
 * separates (a non-breaking or em space is content). The oracle
 * below is the pattern split itself, so a drift in the whitespace
 * set or an edge ruling fails here rather than in a pack parse.
 */
class WhitespaceSplitContractTest {

    @Test
    void rulingsMatchThePatternSplit() {
        assertEquals(List.of("stone"),
                WhitespaceSplit.splitAsciiWhitespace("stone"));
        assertEquals(List.of("stone", "dirt", "sand"),
                WhitespaceSplit.splitAsciiWhitespace("stone   dirt\tsand"));
        // Every ASCII \s member separates: space, tab, LF, VT, FF, CR.
        assertEquals(List.of("a", "b", "c", "d", "e", "f", "g"),
                WhitespaceSplit.splitAsciiWhitespace("a b\tc\nd\u000Be\ff\rg"));
        assertEquals(List.of("", "a", "b"),
                WhitespaceSplit.splitAsciiWhitespace(" a b "));
        assertEquals(List.of(""), WhitespaceSplit.splitAsciiWhitespace(""));
        assertEquals(List.of(), WhitespaceSplit.splitAsciiWhitespace(" \t\n"));
        // \s is ASCII-only here: NBSP and em space do not separate.
        assertEquals(List.of("a\u00A0b"),
                WhitespaceSplit.splitAsciiWhitespace("a\u00A0b"));
        assertEquals(List.of("a\u2003b"),
                WhitespaceSplit.splitAsciiWhitespace("a\u2003b"));
    }

    @Test
    void oracleFuzzAcrossTheWhitespaceSet() {
        char[] alphabet = {'a', 'b', ' ', '\t', '\n', '\u000B', '\f', '\r',
                '\u00A0', '\u2003', '\u212A', '_', '0', ':'};
        Random random = new Random(42);
        for (int t = 0; t < 20_000; t++) {
            int length = random.nextInt(40);
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < length; i++) {
                text.append(alphabet[random.nextInt(alphabet.length)]);
            }
            String s = text.toString();
            assertEquals(Arrays.asList(s.split("\\s+")),
                    WhitespaceSplit.splitAsciiWhitespace(s), () -> "input: " + s);
        }
    }

    @Test
    void resultIsImmutable() {
        assertThrows(UnsupportedOperationException.class,
                () -> WhitespaceSplit.splitAsciiWhitespace("a b").add("c"));
        assertThrows(UnsupportedOperationException.class,
                () -> WhitespaceSplit.splitAsciiWhitespace("stone").add("c"));
    }
}
