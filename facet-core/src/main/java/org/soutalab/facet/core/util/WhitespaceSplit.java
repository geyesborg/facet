package org.soutalab.facet.core.util;

import java.util.Arrays;
import java.util.List;

/**
 * The one shared ASCII-whitespace token split for pack property
 * lists, so the whitespace set and the split rulings live in a
 * single place with a single equality corpus instead of being
 * re-scanned per caller (the {@code LineSplit} shape).
 *
 * <p>The separator set is the regex {@code \s} set exactly - space,
 * tab, LF, VT, FF, CR - and nothing else: a non-breaking or em
 * space stays inside a token. The rulings are the pattern split's
 * limit-0 rulings exactly: a leading whitespace run yields a
 * leading empty token, trailing empty tokens are dropped, empty
 * text yields one empty token, and all-whitespace text yields
 * none. Callers that trim and blank-check first never see the
 * edges, but they are kept so the split stays a drop-in for the
 * pattern it replaced.
 *
 * <p>One pass over the text: the first token is scanned before
 * anything is allocated, so a single token returns as itself with
 * no array at all; longer lists fill a presized growing array.
 * No state, no cache: the result is a fresh immutable list.
 */
public final class WhitespaceSplit {

    private WhitespaceSplit() {
    }

    /** Split on ASCII whitespace runs, limit-0 rulings exact. */
    public static List<String> splitAsciiWhitespace(String text) {
        int length = text.length();
        if (length == 0) {
            return List.of("");
        }
        int i = 0;
        boolean leadingEmpty = false;
        if (isAsciiWhitespace(text.charAt(0))) {
            leadingEmpty = true;
            while (i < length && isAsciiWhitespace(text.charAt(i))) {
                i++;
            }
            if (i == length) {
                return List.of();
            }
        }
        int start = i;
        while (i < length && !isAsciiWhitespace(text.charAt(i))) {
            i++;
        }
        if (i == length && !leadingEmpty) {
            return List.of(text);
        }
        String[] tokens = new String[Math.max(4, length / 8)];
        int token = 0;
        if (leadingEmpty) {
            tokens[token++] = "";
        }
        tokens[token++] = text.substring(start, i);
        while (i < length) {
            while (i < length && isAsciiWhitespace(text.charAt(i))) {
                i++;
            }
            if (i == length) {
                break;
            }
            start = i;
            while (i < length && !isAsciiWhitespace(text.charAt(i))) {
                i++;
            }
            if (token == tokens.length) {
                tokens = Arrays.copyOf(tokens, token * 2);
            }
            tokens[token++] = text.substring(start, i);
        }
        return List.of(token == tokens.length
                ? tokens : Arrays.copyOf(tokens, token));
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B'
                || c == '\f' || c == '\r';
    }
}
