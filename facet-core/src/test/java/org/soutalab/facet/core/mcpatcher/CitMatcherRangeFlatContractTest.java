package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Second-round perf audit seat 342 (under #1822):
 * {@code CitMatcher.parseRange} rescanned every bound (plain-token
 * scan, bound-end scan, signed-zero rescan, parse rescan) and
 * landed each pair in its own {@code long[]} inside a list, on the
 * {@code rangeMatches} per-evaluation reparse path. Each bound is
 * now scanned and accumulated in one pass into one flat pair array.
 * Every case pins the exact previous rulings against a pre-change
 * oracle: the {@code \s} token separator set, open upper bound
 * 65535, parenthesised negative bounds, plain negatives refusing
 * as range bounds, reversed and signed-zero bounds refusing whole,
 * ASCII-only digits, and {@code long} overflow refusing whole
 * while {@code Long.MIN_VALUE}/{@code MAX_VALUE} still parse.
 */
class CitMatcherRangeFlatContractTest {

    private static boolean isRawSpace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n'
                || c == '\u000B' || c == '\f';
    }

    private static boolean oracleSignedZero(String bound) {
        String t = bound.startsWith("(")
                ? bound.substring(1, bound.length() - 1) : bound;
        return t.startsWith("-") && t.length() > 1
                && t.substring(1).chars().allMatch(c -> c == '0');
    }

    /** The previous production shape, as the ruling oracle. */
    private static long[] oracle(String spec) {
        if (spec == null || spec.chars().allMatch(c -> isRawSpace((char) c))) {
            return null;
        }
        List<long[]> ranges = new ArrayList<>();
        int pos = 0;
        int len = spec.length();
        while (pos < len) {
            while (pos < len && isRawSpace(spec.charAt(pos))) {
                pos++;
            }
            if (pos >= len) {
                break;
            }
            int start = pos;
            while (pos < len && !isRawSpace(spec.charAt(pos))) {
                pos++;
            }
            String token = spec.substring(start, pos);
            try {
                if (token.matches("-?\\d+")) {
                    if (oracleSignedZero(token)) {
                        return null;
                    }
                    long value = Long.parseLong(token);
                    ranges.add(new long[]{value, value});
                    continue;
                }
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(\\(-\\d+\\)|\\d+)-(\\(-\\d+\\)|\\d+)?")
                        .matcher(token);
                if (!m.matches() || oracleSignedZero(m.group(1))
                        || (m.group(2) != null && oracleSignedZero(m.group(2)))) {
                    return null;
                }
                long lo = Long.parseLong(m.group(1).startsWith("(")
                        ? m.group(1).substring(1, m.group(1).length() - 1)
                        : m.group(1));
                long hi = m.group(2) == null ? 65535L
                        : Long.parseLong(m.group(2).startsWith("(")
                                ? m.group(2).substring(1, m.group(2).length() - 1)
                                : m.group(2));
                if (lo > hi) {
                    return null;
                }
                ranges.add(new long[]{lo, hi});
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (ranges.isEmpty()) {
            return null;
        }
        long[] flat = new long[ranges.size() * 2];
        for (int i = 0; i < ranges.size(); i++) {
            flat[i * 2] = ranges.get(i)[0];
            flat[i * 2 + 1] = ranges.get(i)[1];
        }
        return flat;
    }

    private static void assertSameAsOracle(String spec) {
        long[] expected = oracle(spec);
        long[] actual = CitMatcher.parseRange(spec);
        if (expected == null) {
            assertNull(actual, String.valueOf(spec));
        } else {
            assertArrayEquals(expected, actual, String.valueOf(spec));
        }
    }

    @Test
    void pinnedRulingsAreExact() {
        String[] specs = {
            "5-9", "5-", "(-9)-(-5)", "(-9)-", "007-009", "9-5",
            "(-0)-5", "5-(-00)", "-0", "-00", "0", "-5", "+5-9",
            "5-+9", "5-9-12", "-5-9", "5--9", "(-9)5", "(-9)", "(-)-5",
            "(--5)-9", "(-9)-(-5)extra", "5\u00A09", "\u0665-\u0669",
            "  \t ", "", "garbage-token", "x5-9", "\u001C",
            "  1-2\t3\n4-5\r\n6  ", "1\u000B2\f3", "5-9 20-30 x",
            "9223372036854775807", "9223372036854775808",
            "-9223372036854775808", "-9223372036854775809",
            "(-9223372036854775808)-9223372036854775807",
            "99999999999999999999-9", "5-99999999999999999999",
            "00000000000000000000000005-00000000000000000000000009",
            "-", "(", ")", "(-", "5-(-9", "5-9)",
            // Growth past the first pair, exact flat length.
            "1-2 3-4 5-6 7-8 9-10 11-12 13-14 15-16 17-18 19-20",
            "1 2 3", "1 2 3 4 5",
        };
        for (String spec : specs) {
            assertSameAsOracle(spec);
        }
        assertSameAsOracle(null);
    }

    @Test
    void randomizedSpecsMatchThePreChangeOracle() {
        String[] pieces = {
            "0", "5", "-5", "(-9)", "(-0)", "-0", "-00", "10-20", "5-",
            "(-9)-(-5)", " ", "\t", "a", "1-2-3", "9223372036854775807",
            "9223372036854775808", "(-9223372036854775808)",
            "-9223372036854775808", "20-10", "(", ")", "-", "", "+5",
            "007-009", "5--9", "5\u00A09", "\u0665", "\u000B", "\f",
            "\r\n", "\u001C", "65535", "99999999999999999999",
        };
        Random random = new Random(342L);
        for (int i = 0; i < 20000; i++) {
            StringBuilder spec = new StringBuilder();
            int count = 1 + random.nextInt(5);
            for (int j = 0; j < count; j++) {
                if (j > 0 && random.nextBoolean()) {
                    spec.append(random.nextBoolean() ? " " : "\t");
                }
                spec.append(pieces[random.nextInt(pieces.length)]);
            }
            assertSameAsOracle(spec.toString());
        }
    }
}
